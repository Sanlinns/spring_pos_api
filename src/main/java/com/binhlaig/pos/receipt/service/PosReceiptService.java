
package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.modules.product.PyiSaleConversion;

import com.binhlaig.pos.modules.product.QuantityPolicy;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.modules.product.Product;
import com.binhlaig.pos.modules.product.ProductRepository;
import com.binhlaig.pos.receipt.dto.AuthenticatedUserInfo;
import com.binhlaig.pos.receipt.dto.ReceiptCreateRequest;
import com.binhlaig.pos.receipt.dto.ReceiptItemRequest;
import com.binhlaig.pos.receipt.dto.ReceiptItemResponse;
import com.binhlaig.pos.receipt.dto.ReceiptListResponse;
import com.binhlaig.pos.receipt.dto.ReceiptResponse;
import com.binhlaig.pos.receipt.entity.PosReceipt;
import com.binhlaig.pos.receipt.entity.PosReceiptItem;
import com.binhlaig.pos.receipt.repository.PosReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import java.time.format.DateTimeFormatter;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PosReceiptService {

    private final PosReceiptRepository receiptRepository;
    private final ProductRepository productRepository;
    private final PlanLimitService planLimitService;
    private final com.binhlaig.pos.factory.stock.FactoryStockService factoryStock;
    private final com.binhlaig.pos.modules.product.StockService stockService;
    private final com.binhlaig.pos.modules.product.StockRequestService stockRequests;
    private final PosPriceOverridePolicy priceOverrides;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.core.env.Environment environment;

    @Transactional
    public ReceiptResponse createReceipt(
            ReceiptCreateRequest request,
            AuthenticatedUserInfo userInfo
    ) {
        if (request == null || userInfo == null || userInfo.getShopId() == null)
            throw new IllegalArgumentException("Receipt and shop are required");
        try {
            ReceiptResponse result = stockRequests.execute(userInfo.getShopId(), request.getRequestId(), "POS",
                    request, ReceiptResponse.class, () -> createReceiptOnce(request, userInfo));
            // Cached checkout responses retain request identity, but cannot resurrect a voided sale.
            if (result != null && result.getReceiptNo() != null) {
                receiptRepository.findByReceiptNoAndShopId(result.getReceiptNo(), userInfo.getShopId())
                        .filter(r -> "VOIDED".equals(r.getStatus()))
                        .ifPresent(r -> { throw new ReceiptVoidException(org.springframework.http.HttpStatus.CONFLICT,
                                "RECEIPT_ALREADY_VOIDED", "This checkout request belongs to a voided receipt; use receipt history"); });
            }
            return result;
        } catch (ReceiptPricingException rejected) {
            rejected.observeTransactionCompletion();
            throw rejected;
        }
    }

    private ReceiptResponse createReceiptOnce(ReceiptCreateRequest request, AuthenticatedUserInfo userInfo) {
        if (request == null) {
            throw new IllegalArgumentException("Receipt request is empty.");
        }

        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("Receipt items are empty.");
        }

        if (userInfo == null || userInfo.getShopId() == null) {
            throw new IllegalArgumentException("Shop info not found.");
        }

        planLimitService.assertCanCreateReceipt(userInfo.getShopId());

        var productIds = request.getItems().stream().map(item -> {
            if (item == null || item.getProductId() == null) throw new IllegalArgumentException("productId is required.");
            try { return Long.valueOf(item.getProductId().trim()); }
            catch (NumberFormatException invalid) { throw new IllegalArgumentException("Invalid productId"); }
        }).toList();
        stockRequests.lockProducts(userInfo.getShopId(), productIds);
        factoryStock.lockForProducts(userInfo.getShopId(), productIds);
        // Validate combined demand while every product is locked; keep each sale line's price separate.
        var quantities = new java.util.HashMap<Long, BigDecimal>();
        for (ReceiptItemRequest item : request.getItems()) {
            Long id = Long.valueOf(item.getProductId().trim());
            Product product = productRepository.findByIdAndShopIdForUpdate(id, userInfo.getShopId())
                    .orElseThrow(() -> new IllegalArgumentException("Product not found in this shop."));
            available(product);
            BigDecimal qty = ReceiptQuantity.validate(item.getQty(), product.getUnit());
            ReceiptQuantity.validateSale(qty, product, item.getSaleUnit(), item.getSaleQuantity());
            quantities.merge(id, qty, BigDecimal::add);
            if (!factoryStock.mapped(product) && quantities.get(id).compareTo(nullToZero(product.getProductQuantityAmount())) > 0)
                throw insufficientStock();
        }

        PosReceipt receipt = PosReceipt.builder()
                .receiptNo(generateReceiptNo())

                .staffId(String.valueOf(userInfo.getStaffAccountId() != null ? userInfo.getStaffAccountId() : userInfo.getUserId()))
                .staffName(userInfo.getName())
                .staffRole(userInfo.getRole())

                .paymentMethod(requiredText(request.getPaymentMethod(), "paymentMethod"))
                .subtotal(nullToZero(request.getSubtotal()))
                .taxAmount(nullToZero(request.getTaxAmount()))
                .discountPercent(nullToZero(request.getDiscountPercent()))
                .grandTotal(nullToZero(request.getGrandTotal()))
                .cashGiven(nullToZero(request.getCashGiven()))
                .changeAmount(nullToZero(request.getChangeAmount()))

                .shopId(userInfo.getShopId())
                .shopCode(userInfo.getShopCode())
                .shopName(userInfo.getShopName())
                .shopAddress(userInfo.getShopAddress())

                .createdByUserId(userInfo.getUserId())
                .createdByStaffId(userInfo.getStaffAccountId())
                .createdByUsername(userInfo.getUsername())
                .createdByName(userInfo.getName())
                .createdByRole(userInfo.getRole())

                .status("COMPLETED")
                .createdAtUtc(java.time.Instant.now())
                .build();

        int line = 0;
        for (ReceiptItemRequest item : request.getItems()) {
            PosReceiptItem receiptItem = createReceiptItemAndReduceStock(
                    item,
                    userInfo.getShopId(),
                    "POS:" + request.getRequestId() + ":" + line++
            );

            receipt.addItem(receiptItem);
        }

        validateTotals(receipt, request, userInfo);
        PosReceipt saved = receiptRepository.save(receipt);

        return ReceiptResponse.builder()
                .id(saved.getId())
                .receiptNo(saved.getReceiptNo())
                .status(saved.getStatus())
                .grandTotal(saved.getGrandTotal())
                .createdAt(saved.createdAtValue())
                .build();
    }

    private PosReceiptItem createReceiptItemAndReduceStock(
            ReceiptItemRequest item,
            Long shopId,
            String reference
    ) {
        if (item == null) {
            throw new IllegalArgumentException("Receipt item is empty.");
        }

        String rawProductId = item.getProductId();

        if (rawProductId == null || rawProductId.trim().isEmpty()) {
            throw new IllegalArgumentException("productId is required.");
        }

        Long productId;

        try {
            productId = Long.valueOf(rawProductId.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid productId: " + rawProductId);
        }

        Product product = productRepository
                .findByIdAndShopIdForUpdate(productId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Product not found in this shop."));

        available(product);

        BigDecimal soldQty = ReceiptQuantity.validate(item.getQty(), product.getUnit());
        ReceiptQuantity.validateSale(soldQty, product, item.getSaleUnit(), item.getSaleQuantity());

        BigDecimal currentStock = nullToZero(product.getProductQuantityAmount());
        BigDecimal soldQtyValue = soldQty;

        if (!factoryStock.mapped(product) && currentStock.compareTo(soldQtyValue) < 0) {
            throw insufficientStock();
        }

        BigDecimal originalPrice = money(product.getProductPrice(), "product price");
        // Missing price remains catalog-priced for older clients; explicit prices are never silently replaced.
        BigDecimal price = item.getPrice() == null ? originalPrice : money(item.getPrice(), "selling price");
        BigDecimal discount = percent(nullToZero(product.getProductDiscount()));
        same(item.getDiscountPercent(), discount, "discountPercent");
        BigDecimal factor = BigDecimal.ONE.subtract(discount.movePointLeft(2));
        BigDecimal normalLineTotal = money(round(originalPrice.multiply(soldQty)), "normalLineTotal");
        BigDecimal catalogLineTotal = round(originalPrice.multiply(soldQty).multiply(factor));
        boolean custom = item.getCustomLineTotal() != null;
        BigDecimal lineTotal;
        if (custom) {
            lineTotal = money(item.getCustomLineTotal(), "customLineTotal");
            if (lineTotal.signum() <= 0) throw invalidPrice("customLineTotal must be positive");
            // Total-price clients send either the catalog reference or the effective selling price.
            // The exact total is authoritative; never reconstruct it from a rounded unit price.
            if (item.getPrice() != null && price.compareTo(originalPrice) != 0)
                same(price, round(lineTotal.divide(soldQty, 12, java.math.RoundingMode.HALF_UP)), "price");
        } else {
            lineTotal = round(price.multiply(soldQty).multiply(factor));
        }
        boolean overridden = custom ? lineTotal.compareTo(catalogLineTotal) != 0 : price.compareTo(originalPrice) != 0;
        com.binhlaig.pos.auth.AccountContextService.Context overrideActor = null;
        if (overridden) {
            if (!custom && price.signum() == 0) throw invalidPrice("Custom selling price must be greater than zero");
            if (factoryStock.mapped(product)) throw new ReceiptPricingException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "PRICE_OVERRIDE_NOT_ALLOWED", "Price overrides are not supported for Factory inventory");
            overrideActor = custom ? priceOverrides.authorizeLineTotal(product, lineTotal, soldQty) : priceOverrides.authorize(product, price);
        }
        same(item.getLineTotal(), lineTotal, "lineTotal");
        BigDecimal effectivePrice = lineTotal.divide(soldQty, 12, java.math.RoundingMode.HALF_UP);
        if (custom) price = money(round(effectivePrice), "selling price");
        boolean taxable = item.getTaxable() == null || item.getTaxable();
        if (taxRate(shopId).signum() > 0) {
            String configured = environment.getProperty("pos.receipts.shops." + shopId + ".products." + productId + ".taxable", "true");
            if (!List.of("true", "false").contains(configured)) throw new IllegalArgumentException("Invalid server taxable configuration");
            boolean authoritativeTaxable = Boolean.parseBoolean(configured);
            if (item.getTaxable() != null && taxable != authoritativeTaxable)
                throw new IllegalArgumentException("Inconsistent or unauthorized taxable flag");
            taxable = authoritativeTaxable;
        }
        stockService.sell(product, soldQtyValue, reference);
        productRepository.save(product);

        return PosReceiptItem.builder()
                .productId(String.valueOf(product.getId()))
                .barcode(product.getBarcode())
                .sku(product.getSku())
                .productName(requiredText(product.getProductName(), "productName"))
                .qty(soldQty)
                .price(price)
                .originalUnitPrice(originalPrice)
                .priceOverridden(overridden)
                .priceOverrideUserId(overrideActor == null ? null : overrideActor.getUserId())
                .priceOverrideStaffId(overrideActor == null ? null : overrideActor.getStaffId())
                .priceOverriddenAt(overridden ? java.time.Instant.now() : null)
                .customLineTotal(item.getCustomLineTotal())
                .normalLineTotal(normalLineTotal)
                .effectiveUnitPrice(effectivePrice)
                .priceDifference(lineTotal.subtract(normalLineTotal))
                .saleUnit(item.getSaleUnit() == null ? null : ReceiptQuantity.normalize(item.getSaleUnit()))
                .saleQuantity(item.getSaleQuantity())
                .stockUnit(product.getUnit())
                .saleUnitLabel(ReceiptQuantity.normalize(item.getSaleUnit()).equals("cup") ? PyiSaleConversion.LABEL :
                        ReceiptQuantity.isViss(product.getUnit()) && ReceiptQuantity.isKyattha(item.getSaleUnit()) ? "\u1000\u103b\u1015\u103a\u101e\u102c\u1038" : product.getUnit())
                .conversionFactorSnapshot(ReceiptQuantity.normalize(item.getSaleUnit()).equals("cup") ? PyiSaleConversion.STOCK_PER_UNIT :
                    ReceiptQuantity.isViss(product.getUnit()) && ReceiptQuantity.isKyattha(item.getSaleUnit()) ? new BigDecimal("0.01") : BigDecimal.ONE)
                .discountPercent(discount)
                .taxable(taxable)
                .lineTotal(lineTotal)
                .unitCostAtSale(product.getAverageInventoryCost())
                .build();
    }

    @Transactional(readOnly = true)
    public List<ReceiptListResponse> getMyReceipts(AuthenticatedUserInfo userInfo) {
        if (userInfo == null || userInfo.getShopId() == null || (userInfo.getUserId() == null && userInfo.getStaffAccountId() == null)) {
            throw new RuntimeException("Login user not found.");
        }

        List<PosReceipt> receipts =
                userInfo.getStaffAccountId() != null ? receiptRepository.findByShopIdAndCreatedByStaffIdOrderByCreatedAtDesc(userInfo.getShopId(), userInfo.getStaffAccountId()) : receiptRepository.findByShopIdAndCreatedByUserIdOrderByCreatedAtDesc(userInfo.getShopId(), userInfo.getUserId());

        return receipts.stream()
                .map(this::toListResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ReceiptListResponse> getShopReceipts(AuthenticatedUserInfo userInfo) {
        if (userInfo == null || userInfo.getShopId() == null) {
            throw new RuntimeException("Shop info not found.");
        }

        List<PosReceipt> receipts =
                receiptRepository.findByShopIdOrderByCreatedAtDesc(
                        userInfo.getShopId()
                );

        return receipts.stream()
                .map(this::toListResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ReceiptListResponse getReceiptByNo(
            String receiptNo,
            AuthenticatedUserInfo userInfo
    ) {
        if (receiptNo == null || receiptNo.trim().isEmpty()) {
            throw new IllegalArgumentException("Receipt No is required.");
        }

        if (userInfo == null || userInfo.getShopId() == null) {
            throw new IllegalArgumentException("Shop info not found.");
        }

        PosReceipt receipt = receiptRepository
                .findByReceiptNoAndShopId(receiptNo.trim(), userInfo.getShopId())
                .orElseThrow(() -> new IllegalArgumentException("Receipt not found."));

        return toListResponse(receipt);
    }

    @Transactional
    public ReceiptListResponse voidReceipt(String receiptNo, AuthenticatedUserInfo actor) {
        if (actor == null || actor.getShopId() == null || (actor.getUserId() == null && actor.getStaffAccountId() == null))
            throw new ReceiptVoidException(org.springframework.http.HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required");
        if (!List.of("ADMIN", "OWNER").contains(String.valueOf(actor.getRole())))
            throw new ReceiptVoidException(org.springframework.http.HttpStatus.FORBIDDEN, "RECEIPT_VOID_FORBIDDEN", "Only ADMIN or OWNER accounts may void receipts");
        if (receiptNo == null || receiptNo.isBlank())
            throw new ReceiptVoidException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_RECEIPT_NUMBER", "Receipt number required");
        stockRequests.lockShop(actor.getShopId());
        PosReceipt receipt = receiptRepository.findForVoid(receiptNo.trim(), actor.getShopId())
                .orElseThrow(() -> new ReceiptVoidException(org.springframework.http.HttpStatus.NOT_FOUND,
                        "RECEIPT_NOT_FOUND", "Receipt not found in this shop"));
        if ("VOIDED".equals(receipt.getStatus())) return toListResponse(receipt);
        if (!"COMPLETED".equals(receipt.getStatus()))
            throw new ReceiptVoidException(org.springframework.http.HttpStatus.CONFLICT, "INVALID_RECEIPT_STATUS", "Only COMPLETED receipts may be voided");
        factoryStock.assertReceiptVoidAllowed(receipt);
        var quantities = new java.util.TreeMap<Long, BigDecimal>();
        if (receipt.getItems() == null || receipt.getItems().isEmpty())
            throw reversalFailed("Receipt has no stock items; manual reconciliation required");
        for (PosReceiptItem item : receipt.getItems()) {
            Long id;
            try { id = Long.valueOf(item.getProductId()); }
            catch (RuntimeException invalid) { throw reversalFailed("Receipt contains an invalid product reference"); }
            if (id <= 0 || item.getQty() == null || item.getQty().signum() <= 0 || item.getQty().stripTrailingZeros().scale() > QuantityPolicy.scale(item.getStockUnit()))
                throw new ReceiptVoidException(org.springframework.http.HttpStatus.CONFLICT, "INVALID_REVERSAL_QUANTITY", "Receipt contains an invalid stock quantity");
            quantities.merge(id, item.getQty(), BigDecimal::add);
        }
        // TreeMap order matches checkout's product row lock order under the shop lock.
        var products = new java.util.ArrayList<Product>();
        for (Long id : quantities.keySet()) {
            Product product = productRepository.findByIdAndShopIdForUpdate(id, actor.getShopId())
                    .orElseThrow(() -> reversalFailed("Receipt product no longer exists in this shop"));
            if (factoryStock.mapped(product) || factoryStock.hasFactorySaleHistory(product))
                throw new ReceiptVoidException(org.springframework.http.HttpStatus.CONFLICT, "FACTORY_REVERSAL_NOT_SUPPORTED", "Factory receipt reversal requires warehouse reconciliation");
            if (product.getDeletedAt() != null || receipt.getCreatedAtUtc() == null || product.getStockTrackingStartedAt() == null
                    || receipt.getCreatedAtUtc().isBefore(product.getStockTrackingStartedAt()))
                throw reversalFailed("Deleted or pre-tracking product sale requires manual reconciliation");
            products.add(product);
        }
        for (Product product : products)
            stockService.reverseSale(product, quantities.get(product.getId()), "VOID:" + receipt.getReceiptNo(), "Receipt cancelled");
        receipt.setStatus("VOIDED");
        receipt.setVoidedAt(java.time.Instant.now());
        receipt.setVoidedByUserId(actor.getUserId());
        receipt.setVoidedByStaffId(actor.getStaffAccountId());
        receipt.setVoidReason("Receipt cancelled");
        receiptRepository.flush();
        return toListResponse(receipt);
    }

    private static ReceiptVoidException reversalFailed(String message) {
        return new ReceiptVoidException(org.springframework.http.HttpStatus.CONFLICT, "STOCK_REVERSAL_FAILED", message);
    }

    private ReceiptListResponse toListResponse(PosReceipt receipt) {
        return ReceiptListResponse.builder()
                .id(receipt.getId())
                .receiptNo(receipt.getReceiptNo())

                .staffId(receipt.getStaffId())
                .staffName(receipt.getStaffName())
                .staffRole(receipt.getStaffRole())

                .paymentMethod(receipt.getPaymentMethod())
                .subtotal(nullToZero(receipt.getSubtotal()))
                .taxAmount(nullToZero(receipt.getTaxAmount()))
                .discountPercent(nullToZero(receipt.getDiscountPercent()))
                .grandTotal(nullToZero(receipt.getGrandTotal()))
                .cashGiven(nullToZero(receipt.getCashGiven()))
                .changeAmount(nullToZero(receipt.getChangeAmount()))

                .shopId(receipt.getShopId())
                .shopCode(receipt.getShopCode())
                .shopName(receipt.getShopName())
                .shopAddress(receipt.getShopAddress())

                .createdByUserId(receipt.getCreatedByUserId())
                .createdByStaffId(receipt.getCreatedByStaffId())
                .createdByUsername(receipt.getCreatedByUsername())
                .createdByName(receipt.getCreatedByName())
                .createdByRole(receipt.getCreatedByRole())

                .voidedAt(receipt.getVoidedAt())
                .voidedByUserId(receipt.getVoidedByUserId())
                .voidedByStaffId(receipt.getVoidedByStaffId())
                .voidReason(receipt.getVoidReason())
                .status(receipt.getStatus())
                .createdAt(receipt.createdAtValue())

                .items(
                        receipt.getItems() == null
                                ? List.of()
                                : receipt.getItems()
                                  .stream()
                                  .map(this::toItemResponse)
                                  .toList()
                )
                .build();
    }

    private ReceiptItemResponse toItemResponse(PosReceiptItem item) {
        return ReceiptItemResponse.builder()
                .id(item.getId())
                .productId(item.getProductId())
                .barcode(item.getBarcode())
                .sku(item.getSku())
                .productName(item.getProductName())
                .qty(item.getQty())
                .price(nullToZero(item.getPrice()))
                .originalUnitPrice(item.getOriginalUnitPrice())
                .priceOverridden(item.getPriceOverridden())
                .priceOverrideUserId(item.getPriceOverrideUserId())
                .priceOverrideStaffId(item.getPriceOverrideStaffId())
                .priceOverriddenAt(item.getPriceOverriddenAt())
                .customLineTotal(item.getCustomLineTotal())
                .normalLineTotal(item.getNormalLineTotal())
                .effectiveUnitPrice(item.getEffectiveUnitPrice())
                .priceDifference(item.getPriceDifference())
                .saleUnit(item.getSaleUnit())
                .saleQuantity(item.getSaleQuantity())
                .stockUnit(item.getStockUnit())
                .saleUnitLabel(item.getSaleUnitLabel())
                .conversionFactorSnapshot(item.getConversionFactorSnapshot())
                .discountPercent(nullToZero(item.getDiscountPercent()))
                .taxable(item.getTaxable())
                .lineTotal(nullToZero(item.getLineTotal()))
                .unitCostAtSale(item.getUnitCostAtSale())
                .costOfGoodsSold(item.getCostOfGoodsSold())
                .grossProfit(item.getGrossProfit())
                .build();
    }

    private String generateReceiptNo() {
        String time = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());

        return "R-" + time + "-" + java.util.UUID.randomUUID();
    }

    private void validateTotals(PosReceipt receipt, ReceiptCreateRequest request, AuthenticatedUserInfo user) {
        BigDecimal subtotal = receipt.getItems().stream().map(PosReceiptItem::getLineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal discount = percent(nullToZero(request.getDiscountPercent()));
        if (discount.signum() != 0 && !List.of("OWNER", "ADMIN", "ROLE_OWNER", "ROLE_ADMIN").contains(String.valueOf(user.getRole())))
            throw new IllegalArgumentException("Only owners/admins may authorize receipt discounts");
        BigDecimal factor = BigDecimal.ONE.subtract(discount.movePointLeft(2));
        // Receipt-level discount allocation conserves actual net revenue, excluding sales tax.
        BigDecimal cumulative = BigDecimal.ZERO, allocatedRevenue = BigDecimal.ZERO;
        for (PosReceiptItem item : receipt.getItems()) {
            cumulative = cumulative.add(item.getLineTotal());
            BigDecimal target = round(cumulative.multiply(factor));
            BigDecimal revenue = target.subtract(allocatedRevenue);
            allocatedRevenue = target;
            if (item.getUnitCostAtSale() != null) {
                BigDecimal cogs = item.getQty().multiply(item.getUnitCostAtSale()).setScale(8, java.math.RoundingMode.HALF_UP);
                item.setCostOfGoodsSold(cogs);
                item.setGrossProfit(revenue.subtract(cogs));
            }
        }
        // No tax configuration existed in the POS service. Explicit server configuration replaces client authority.
        BigDecimal rate = taxRate(user.getShopId());
        BigDecimal taxable = receipt.getItems().stream().filter(i -> Boolean.TRUE.equals(i.getTaxable()))
                .map(PosReceiptItem::getLineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tax = round(taxable.multiply(factor).multiply(rate.movePointLeft(2)));
        BigDecimal grand = round(subtotal.multiply(factor)).add(tax);
        same(request.getSubtotal(), subtotal, "subtotal");
        same(request.getTaxAmount(), tax, "taxAmount");
        same(request.getGrandTotal(), grand, "grandTotal");
        BigDecimal cash = money(nullToZero(request.getCashGiven()), "cashGiven");
        boolean cashPayment = "CASH".equalsIgnoreCase(receipt.getPaymentMethod());
        // Missing cash retains support for clients which do not track tender; explicitly supplied tender must cover the sale.
        if (cashPayment && request.getCashGiven() != null && cash.compareTo(grand) < 0)
            throw new IllegalArgumentException("Insufficient cashGiven");
        BigDecimal change = cashPayment && request.getCashGiven() != null ? cash.subtract(grand) : BigDecimal.ZERO;
        if (!cashPayment && cash.signum() != 0) throw new IllegalArgumentException("cashGiven requires CASH payment");
        same(request.getChangeAmount(), change, "changeAmount");
        receipt.setSubtotal(subtotal); receipt.setTaxAmount(tax); receipt.setGrandTotal(grand);
        receipt.setDiscountPercent(discount); receipt.setCashGiven(cash); receipt.setChangeAmount(change);
    }

    private static BigDecimal round(BigDecimal value) {
        return value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private BigDecimal taxRate(Long shopId) {
        return percent(environment == null ? BigDecimal.ZERO : new BigDecimal(environment.getProperty(
                "pos.receipts.shops." + shopId + ".tax-rate-percent", "0")));
    }

    private static BigDecimal money(BigDecimal value, String field) {
        if (value == null || value.signum() < 0 || value.stripTrailingZeros().scale() > 2
                || value.compareTo(new BigDecimal("9999999999999.99")) > 0)
            throw invalidPrice(field + " requires nonnegative money with at most 2 decimal places");
        return value;
    }

    private static BigDecimal percent(BigDecimal value) {
        money(value, "percent");
        if (value.compareTo(new BigDecimal("100")) > 0) throw new IllegalArgumentException("Percent must be <= 100");
        return value;
    }

    private static void same(BigDecimal supplied, BigDecimal expected, String field) {
        money(expected, field);
        if (supplied != null && money(supplied, field).compareTo(expected) != 0)
            throw ReceiptPricingException.totalMismatch(field, supplied, expected);
    }

    private static ReceiptPricingException invalidPrice(String message) {
        return new ReceiptPricingException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_CUSTOM_PRICE", message);
    }

    private static ReceiptPricingException insufficientStock() {
        return new ReceiptPricingException(org.springframework.http.HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "Insufficient stock for the combined sale quantity");
    }

    private static void available(Product product) {
        if (product.getDeletedAt() != null || !Boolean.TRUE.equals(product.getAvailableForSale()))
            throw new IllegalStateException(product.getProductName() + " is currently unavailable for sale.");
    }

    private BigDecimal nullToZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private String requiredText(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(fieldName + " is required.");
        }

        return value.trim();
    }

    private String formatQuantity(BigDecimal value) {
        return nullToZero(value).stripTrailingZeros().toPlainString();
    }
}
