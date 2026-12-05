package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.factory.stock.FactoryStockService;
import com.binhlaig.pos.modules.product.*;
import com.binhlaig.pos.receipt.dto.*;
import com.binhlaig.pos.receipt.entity.PosReceipt;
import com.binhlaig.pos.receipt.repository.PosReceiptRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DecimalReceiptTest {
    ProductRepository products;
    PosReceiptRepository receipts;
    StockMovementRepository movements;
    FactoryStockService factory;
    PosReceiptService service;
    Product product;
    ReceiptCreateRequest request;
    AuthenticatedUserInfo user;
    MockEnvironment overrideEnvironment;
    com.binhlaig.pos.auth.AccountContextService accounts;
    @BeforeEach void setup() {
        products = mock(ProductRepository.class); receipts = mock(PosReceiptRepository.class);
        movements = mock(StockMovementRepository.class); factory = mock(FactoryStockService.class);
        StockRequestService requests = mock(StockRequestService.class);
        when(requests.execute(any(), any(), any(), any(), any(), any()))
                .thenAnswer(i -> ((java.util.function.Supplier<?>) i.getArgument(5)).get());
        accounts = mock(com.binhlaig.pos.auth.AccountContextService.class);
        overrideEnvironment = new MockEnvironment();
        when(accounts.resolve(any())).thenReturn(overrideContext(false,10L,"SUPERMARKET"));
        service = new PosReceiptService(receipts, products, mock(PlanLimitService.class), factory,
                new StockService(movements, factory), requests, new PosPriceOverridePolicy(accounts,overrideEnvironment,mock(org.springframework.jdbc.core.JdbcTemplate.class)));
        product = Product.builder().id(101L).shopId(10L).productName("Onion").unit("viss")
                .productPrice(new BigDecimal("8000")).productDiscount(BigDecimal.ZERO)
                .productQuantityAmount(new BigDecimal("25.50")).soldQuantity(BigDecimal.ZERO).build();
        when(products.findByIdAndShopIdForUpdate(101L, 10L)).thenReturn(Optional.of(product));
        when(receipts.save(any())).thenAnswer(i -> { PosReceipt r = i.getArgument(0); r.setId(1L); return r; });
        request = ReceiptCreateRequest.builder().requestId("decimal").paymentMethod("CASH")
                .items(List.of(ReceiptItemRequest.builder().productId("101").qty(new BigDecimal("0.25")).build())).build();
        user = AuthenticatedUserInfo.builder().shopId(10L).userId(3L).role("STAFF").name("Real staff").build();
    }
    @ParameterizedTest @ValueSource(strings={"0.05", "0.25", "0.50", "1.00"})
    void exactWeightStockLedgerAndTotals(String qty) {
        BigDecimal amount = new BigDecimal(qty);
        request.getItems().getFirst().setQty(amount);
        var response = service.createReceipt(request, user);
        assertThat(response.getGrandTotal()).isEqualByComparingTo(amount.multiply(new BigDecimal("8000")));
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo(new BigDecimal("25.50").subtract(amount));
        assertThat(product.getSoldQuantity()).isEqualByComparingTo(amount);
        verify(movements).save(argThat(m -> m.getQuantityDelta().compareTo(amount.negate()) == 0
                && m.getBalanceAfter().compareTo(product.getProductQuantityAmount()) == 0));
        verify(receipts).save(argThat(r -> r.getItems().getFirst().getQty().compareTo(amount) == 0));
    }
    @ParameterizedTest @ValueSource(strings={"0", "-1", "0.04", "0.001", "10000000000", "26"})
    void invalidOrInsufficientQuantityDoesNotDeduct(String qty) {
        request.getItems().getFirst().setQty(new BigDecimal(qty));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        verify(movements,never()).save(any()); verify(receipts,never()).save(any());
    }
    @Test void missingQuantityRejected() {
        request.getItems().getFirst().setQty(null);
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
    }
    @ParameterizedTest @ValueSource(strings={"piece", "ခု", "bottle", "ဘူး", "pack", "package", "box", "ထုပ်", "carton"})
    void countUnitsRejectFractionsAndAcceptIntegers(String unit) {
        product.setUnit(unit);
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("whole");
        request.getItems().getFirst().setQty(BigDecimal.ONE);
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("8000");
    }
    @ParameterizedTest @ValueSource(strings={"ပိဿာ", "ပိသာ", " VISS "})
    void vissAliasesEnforceMinimum(String unit) {
        assertThatThrownBy(() -> ReceiptQuantity.validate(new BigDecimal("0.04"),unit)).hasMessageContaining("Minimum");
        assertThat(ReceiptQuantity.validate(new BigDecimal("0.25"),unit)).isEqualByComparingTo("0.25");
    }
    @ParameterizedTest @ValueSource(strings={"kg", "g", "litre"})
    void otherUnitsDoNotApplyVissMinimum(String unit) {
        assertThat(ReceiptQuantity.validate(new BigDecimal("0.01"),unit)).isEqualByComparingTo("0.01");
    }
    @Test void kyatthaStockIsNotConverted() {
        product.setUnit("ကျပ်သား"); request.getItems().getFirst().setQty(new BigDecimal("25"));
        service.createReceipt(request,user);
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("0.50");
    }
    @Test void unauthorizedPriceAndDiscountRejectedBeforeStockChange() {
        when(accounts.resolve(any())).thenReturn(overrideContext(true,10L,"SUPERMARKET"));
        var item = request.getItems().getFirst(); item.setPrice(BigDecimal.ONE);
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("403").hasMessageContaining("POS_PRICE_OVERRIDE");
        item.setPrice(null); item.setDiscountPercent(BigDecimal.TEN);
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("discountPercent");
        verify(movements,never()).save(any());
    }
    @Test void lineTotalMismatchRejected() {
        request.getItems().getFirst().setLineTotal(BigDecimal.ONE);
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("lineTotal");
        verify(movements,never()).save(any());
    }
    @Test void shopOwnershipEnforced() {
        user.setShopId(11L);
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("this shop");
        verify(movements,never()).save(any());
    }
    @Test void repeatedProductLinesAccumulate() {
        request.setItems(List.of(request.getItems().getFirst(), request.getItems().getFirst()));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("4000");
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("25.00");
        assertThat(product.getSoldQuantity()).isEqualByComparingTo("0.50");
    }
    @Test void configuredRegionalTaxAndOwnerDiscountAndCashAreCalculated() {
        ReflectionTestUtils.setField(service,"environment",new MockEnvironment().withProperty("pos.receipts.shops.10.tax-rate-percent","5"));
        user.setRole("OWNER"); request.setDiscountPercent(BigDecimal.TEN);
        request.setSubtotal(new BigDecimal("2000")); request.setTaxAmount(new BigDecimal("90"));
        request.setGrandTotal(new BigDecimal("1890")); request.setCashGiven(new BigDecimal("2000")); request.setChangeAmount(new BigDecimal("110"));
        request.setStaffRole("ADMIN"); request.setStaffName("Forged");
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("1890");
        verify(receipts).save(argThat(r -> r.getStaffName().equals("Real staff") && r.getStaffRole().equals("OWNER")));
    }
    @Test void taxableFlagCannotBypassConfiguredShopTax() {
        ReflectionTestUtils.setField(service,"environment",new MockEnvironment().withProperty("pos.receipts.shops.10.tax-rate-percent","5"));
        request.getItems().getFirst().setTaxable(false);
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("taxable");
        verify(movements,never()).save(any());
    }
    @ParameterizedTest @ValueSource(strings={"subtotal", "tax", "grand", "cash", "change", "discount"})
    void inconsistentReceiptAmountsRejected(String field) {
        switch(field) {
            case "subtotal" -> request.setSubtotal(BigDecimal.ONE);
            case "tax" -> request.setTaxAmount(BigDecimal.ONE);
            case "grand" -> request.setGrandTotal(BigDecimal.ONE);
            case "cash" -> request.setCashGiven(BigDecimal.ONE);
            case "change" -> request.setChangeAmount(BigDecimal.ONE);
            case "discount" -> request.setDiscountPercent(BigDecimal.TEN);
        }
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOf(field.equals("discount") || field.equals("cash") ? IllegalArgumentException.class : ReceiptPricingException.class);
        verify(receipts,never()).save(any());
    }
    @Test void equivalentQtySpellingsHaveIdenticalFingerprintsIncludingOldIntegers() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        for (String input : List.of("1", "1.0", "1.00")) {
            var item = mapper.readValue("{\"qty\":" + input + "}", ReceiptItemRequest.class);
            assertThat(mapper.readTree(mapper.writeValueAsString(item)).get("qty").toString()).isEqualTo("1");
        }
        request.getItems().getFirst().setQty(new BigDecimal("0.2500"));
        String a = mapper.writeValueAsString(request);
        request.getItems().getFirst().setQty(new BigDecimal("0.25"));
        assertThat(mapper.writeValueAsString(request)).isEqualTo(a);
    }

    private com.binhlaig.pos.auth.AccountContextService.Context overrideContext(boolean staff, Long shop, String businessType) {
        return new com.binhlaig.pos.auth.AccountContextService.Context(new com.binhlaig.pos.auth.AccountPrincipal(
                staff ? com.binhlaig.pos.auth.AccountPrincipal.AccountType.STAFF : com.binhlaig.pos.auth.AccountPrincipal.AccountType.USER,
                3L,shop,UUID.randomUUID()),com.binhlaig.pos.admin.Shop.builder().id(shop).businessType(businessType).build(),"cashier","Cashier",staff ? "STAFF" : "ADMIN");
    }
    private void enableOverrides() { overrideEnvironment.withProperty("pos.receipts.shops.10.price-override.enabled","true"); }

    @ParameterizedTest @ValueSource(strings={"7500", "8500"})
    void authorizedCustomPriceStoredAuditedAndCatalogUnchanged(String price) {
        enableOverrides(); request.getItems().getFirst().setPrice(new BigDecimal(price));
        BigDecimal total = new BigDecimal(price).multiply(new BigDecimal("0.25"));
        request.setSubtotal(total); request.setGrandTotal(total); request.setCashGiven(new BigDecimal("3000"));
        request.setChangeAmount(new BigDecimal("3000").subtract(total));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo(total);
        assertThat(product.getProductPrice()).isEqualByComparingTo("8000");
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("25.25");
        verify(receipts).save(argThat(r -> {
            var line = r.getItems().getFirst();
            return line.getPrice().compareTo(new BigDecimal(price)) == 0 && line.getOriginalUnitPrice().compareTo(new BigDecimal("8000")) == 0
                    && Boolean.TRUE.equals(line.getPriceOverridden()) && Long.valueOf(3).equals(line.getPriceOverrideUserId())
                    && line.getPriceOverrideStaffId() == null && line.getPriceOverriddenAt() != null;
        }));
    }
    @Test void cashierNeedsExplicitShopGrantAndRequestRoleCannotAuthorize() {
        enableOverrides(); when(accounts.resolve(any())).thenReturn(overrideContext(true,10L,"SUPERMARKET"));
        request.setStaffRole("ADMIN"); user.setRole("ADMIN"); request.getItems().getFirst().setPrice(new BigDecimal("7500"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("403");
        overrideEnvironment.withProperty("pos.receipts.shops.10.price-override.staff-ids","2, 3");
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("1875");
        verify(receipts).save(argThat(r -> Long.valueOf(3).equals(r.getItems().getFirst().getPriceOverrideStaffId())
                && r.getItems().getFirst().getPriceOverrideUserId() == null));
    }
    @ParameterizedTest @ValueSource(strings={"0", "-1", "7500.001", "10000000000000"})
    void invalidCustomPricesAreRejected(String price) {
        enableOverrides(); request.getItems().getFirst().setPrice(new BigDecimal(price));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        verify(movements,never()).save(any());
    }
    @Test void businessPriceLimitEnforced() {
        enableOverrides(); overrideEnvironment.withProperty("pos.receipts.shops.10.price-override.max-unit-price","9000");
        request.getItems().getFirst().setPrice(new BigDecimal("9500"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("business limit");
    }
    @Test void customLineRoundingUsesHalfUp() {
        enableOverrides(); request.getItems().getFirst().setPrice(new BigDecimal("7500.02"));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("1875.01");
    }
    @ParameterizedTest @ValueSource(strings={"FACTORY", "RESTAURANT"})
    void overrideNotEnabledForUnrelatedBusinessModules(String business) {
        enableOverrides(); when(accounts.resolve(any())).thenReturn(overrideContext(false,10L,business));
        request.getItems().getFirst().setPrice(new BigDecimal("7500"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("403");
    }
    @Test void overrideActorCannotBelongToAnotherShop() {
        enableOverrides(); when(accounts.resolve(any())).thenReturn(overrideContext(false,11L,"SUPERMARKET"));
        request.getItems().getFirst().setPrice(new BigDecimal("7500"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("403");
    }
    @Test void sameCatalogPriceDoesNotNeedOverridePermission() {
        request.getItems().getFirst().setPrice(new BigDecimal("8000.00"));
        service.createReceipt(request,user);
        verify(accounts,never()).resolve(any());
        verify(receipts).save(argThat(r -> Boolean.FALSE.equals(r.getItems().getFirst().getPriceOverridden())));
    }
    @Test void duplicateProductWithDifferentAuthorizedPricesKeepsBothAmounts() {
        enableOverrides(); request.setItems(List.of(request.getItems().getFirst(),ReceiptItemRequest.builder()
                .productId("101").qty(new BigDecimal("0.25")).price(new BigDecimal("7500")).build()));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("3875");
        verify(receipts).save(argThat(r -> r.getItems().size()==2
                && r.getItems().getFirst().getLineTotal().compareTo(new BigDecimal("2000"))==0
                && r.getItems().getLast().getLineTotal().compareTo(new BigDecimal("1875"))==0));
    }
    private void potatoTotal(String total) {
        product.setUnit("ပိသာ"); product.setProductPrice(new BigDecimal("4500"));
        product.setProductQuantityAmount(new BigDecimal("1.00"));
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal("0.50")); item.setPrice(new BigDecimal("4500"));
        item.setSaleUnit("KYATTHA"); item.setSaleQuantity(new BigDecimal("50"));
        item.setCustomLineTotal(new BigDecimal(total)); item.setPriceOverride(true);
    }
    @ParameterizedTest @ValueSource(strings={"5000", "1500"})
    void customWeightTotalPreservesExactAmountAndAllAuditValues(String total) {
        enableOverrides(); potatoTotal(total);
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo(total);
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("0.50");
        assertThat(product.getProductPrice()).isEqualByComparingTo("4500");
        verify(receipts).save(argThat(r -> {
            var line=r.getItems().getFirst();
            return line.getLineTotal().compareTo(new BigDecimal(total))==0 && line.getNormalLineTotal().compareTo(new BigDecimal("2250"))==0
                    && line.getEffectiveUnitPrice().compareTo(new BigDecimal(total).multiply(new BigDecimal("2")))==0
                    && line.getPriceDifference().compareTo(new BigDecimal(total).subtract(new BigDecimal("2250")))==0
                    && line.getOriginalUnitPrice().compareTo(new BigDecimal("4500"))==0
                    && line.getPriceOverrideUserId().equals(3L) && line.getPriceOverriddenAt()!=null;
        }));
    }
    @Test void clientOverrideFlagCannotGrantOrBypassPermission() {
        when(accounts.resolve(any())).thenReturn(overrideContext(true,10L,"SUPERMARKET"));
        potatoTotal("5000");
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class).hasMessageContaining("403");
        request.getItems().getFirst().setPriceOverride(false);
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("403");
        verify(movements,never()).save(any());
    }
    @Test void unchangedTotalNeedsNoOverridePermission() {
        potatoTotal("2250"); assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("2250");
        verify(accounts,never()).resolve(any());
        verify(receipts).save(argThat(r -> Boolean.FALSE.equals(r.getItems().getFirst().getPriceOverridden())));
    }
    @ParameterizedTest @ValueSource(strings={"0", "-1", "5000.001", "10000000000000"})
    void invalidCustomTotalsHaveStableCode(String total) {
        enableOverrides(); potatoTotal(total);
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOfSatisfying(ReceiptPricingException.class,
                e -> assertThat(e.getCode()).isEqualTo("INVALID_CUSTOM_PRICE"));
        verify(movements,never()).save(any());
    }
    @ParameterizedTest @ValueSource(strings={"49", "50.5", "0", "-1", "4"})
    void invalidKyatthaMetadataRejected(String saleQty) {
        enableOverrides(); potatoTotal("5000"); request.getItems().getFirst().setSaleQuantity(new BigDecimal(saleQty));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOfSatisfying(ReceiptPricingException.class,
                e -> assertThat(e.getCode()).isEqualTo("INVALID_SALE_QUANTITY"));
        verify(movements,never()).save(any());
    }
    @Test void stockMetadataAndOtherUnitsNeverReceiveDoubleConversion() {
        enableOverrides(); potatoTotal("5000"); var item=request.getItems().getFirst();
        item.setSaleUnit("STOCK"); item.setSaleQuantity(new BigDecimal("0.50"));
        service.createReceipt(request,user); assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("0.50");
        product.setUnit("kg"); item.setSaleUnit("KYATTHA"); item.setSaleQuantity(new BigDecimal("50"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("saleUnit");
    }
    @Test void customTotalCeilingsCheckExactEffectiveUnitPrice() {
        enableOverrides(); potatoTotal("5000"); overrideEnvironment.withProperty("pos.receipts.shops.10.price-override.max-unit-price","9999.99");
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("business limit");
        overrideEnvironment.withProperty("pos.receipts.shops.10.price-override.max-unit-price","10000");
        overrideEnvironment.withProperty("pos.receipts.shops.10.price-override.max-line-total","4999.99");
        assertThatThrownBy(() -> service.createReceipt(request,user)).hasMessageContaining("business limit");
    }
    @Test void differentCustomTotalsForSameProductRemainSeparate() {
        enableOverrides(); potatoTotal("5000");
        var second=ReceiptItemRequest.builder().productId("101").qty(new BigDecimal("0.50")).customLineTotal(new BigDecimal("1500")).build();
        request.setItems(List.of(request.getItems().getFirst(),second));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("6500");
        assertThat(product.getProductQuantityAmount()).isZero();
        verify(receipts).save(argThat(r -> r.getItems().getFirst().getLineTotal().compareTo(new BigDecimal("5000"))==0
                && r.getItems().getLast().getLineTotal().compareTo(new BigDecimal("1500"))==0));
    }
    @Test void combinedQuantityRejectedBeforeAnyDeduction() {
        enableOverrides(); potatoTotal("5000"); product.setProductQuantityAmount(new BigDecimal("0.75"));
        request.setItems(List.of(request.getItems().getFirst(),request.getItems().getFirst()));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOfSatisfying(ReceiptPricingException.class,
                e -> assertThat(e.getCode()).isEqualTo("INSUFFICIENT_STOCK"));
        verify(movements,never()).save(any());
    }
    @Test void totalPriceIsNotRecomputedFromRoundedEffectivePrice() {
        enableOverrides(); potatoTotal("5000"); var item=request.getItems().getFirst();
        item.setQty(new BigDecimal("0.30")); item.setSaleQuantity(new BigDecimal("30"));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("5000");
        verify(receipts).save(argThat(r -> r.getItems().getFirst().getEffectiveUnitPrice().compareTo(new BigDecimal("16666.666666666667"))==0));
    }
    @Test void customTotalRetainsReceiptDiscountAndTaxRules() {
        enableOverrides(); potatoTotal("5000"); product.setProductDiscount(BigDecimal.TEN);
        user.setRole("OWNER"); request.setDiscountPercent(BigDecimal.TEN);
        ReflectionTestUtils.setField(service,"environment",new MockEnvironment().withProperty("pos.receipts.shops.10.tax-rate-percent","5"));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("4725");
    }
    @Test void customTotalErrorsAreStructuredAtApiBoundary() throws Exception {
        when(accounts.resolve(any())).thenReturn(overrideContext(true,10L,"SUPERMARKET"));
        potatoTotal("5000"); var mvc=api(); var mapper=new ObjectMapper();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts").contentType("application/json").content(mapper.writeValueAsString(request)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("PRICE_OVERRIDE_NOT_ALLOWED"));
        when(accounts.resolve(any())).thenReturn(overrideContext(false,10L,"SUPERMARKET"));
        enableOverrides(); request.setGrandTotal(new BigDecimal("2250"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts").contentType("application/json").content(mapper.writeValueAsString(request)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("PRICE_TOTAL_MISMATCH"));
    }
    @Test void ordinaryCountProductSupportsAuthorizedEditableUnitPrice() {
        enableOverrides(); product.setUnit("piece"); product.setProductQuantityAmount(BigDecimal.TEN);
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal("2")); item.setPrice(new BigDecimal("7500"));
        item.setSaleUnit("STOCK"); item.setSaleQuantity(new BigDecimal("2"));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("15000");
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("8");
        assertThat(product.getProductPrice()).isEqualByComparingTo("8000");
    }
    @ParameterizedTest @ValueSource(strings={"piece", "bottle", "package", "box", "carton", "other", "kyattha", "ကျပ်သား"})
    void customStockTotalSupportsAllUnitsAndPreservesCatalogAndAudit(String unit) {
        enableOverrides(); product.setUnit(unit); product.setProductPrice(new BigDecimal("1000"));
        product.setProductQuantityAmount(BigDecimal.TEN);
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal("3"));
        item.setPrice(new BigDecimal("1200")); item.setCustomLineTotal(new BigDecimal("3600"));
        item.setSaleUnit("STOCK"); item.setSaleQuantity(new BigDecimal("3")); item.setLineTotal(new BigDecimal("3600"));
        item.setPriceOverride(false);
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("3600");
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("7");
        assertThat(product.getProductPrice()).isEqualByComparingTo("1000");
        verify(receipts).save(argThat(r -> {
            var line=r.getItems().getFirst();
            return line.getOriginalUnitPrice().compareTo(new BigDecimal("1000"))==0
                    && line.getEffectiveUnitPrice().compareTo(new BigDecimal("1200"))==0
                    && line.getNormalLineTotal().compareTo(new BigDecimal("3000"))==0
                    && Boolean.TRUE.equals(line.getPriceOverridden()) && line.getPriceOverrideUserId().equals(3L)
                    && line.getPriceOverriddenAt()!=null;
        }));
    }
    @ParameterizedTest @ValueSource(strings={"2400", "3600"})
    void stockCustomTotalUsesPermissionForDecreasesAndIncreases(String total) {
        product.setUnit("piece"); product.setProductPrice(new BigDecimal("1000"));
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal("3"));
        item.setCustomLineTotal(new BigDecimal(total)); item.setPriceOverride(true); request.setStaffRole("ADMIN");
        when(accounts.resolve(any())).thenReturn(overrideContext(true,10L,"SUPERMARKET"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOfSatisfying(ReceiptPricingException.class,
                e -> assertThat(e.getCode()).isEqualTo("PRICE_OVERRIDE_NOT_ALLOWED"));
        verify(movements,never()).save(any());
        enableOverrides(); when(accounts.resolve(any())).thenReturn(overrideContext(false,10L,"SUPERMARKET"));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo(total);
    }
    @Test void stockCustomTotalValidatesSubmittedActualAmount() {
        enableOverrides(); product.setUnit("bottle");
        var item=request.getItems().getFirst(); item.setQty(BigDecimal.ONE);
        item.setCustomLineTotal(new BigDecimal("9000")); item.setLineTotal(new BigDecimal("8000"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOfSatisfying(ReceiptPricingException.class,
                e -> assertThat(e.getCode()).isEqualTo("PRICE_TOTAL_MISMATCH"));
        verify(movements,never()).save(any());
    }
    @ParameterizedTest @ValueSource(strings={"0", "-1", "3600.001", "10000000000000"})
    void countCustomTotalRetainsMoneyValidation(String total) {
        enableOverrides(); product.setUnit("package");
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal("3"));
        item.setCustomLineTotal(new BigDecimal(total));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOfSatisfying(ReceiptPricingException.class,
                e -> assertThat(e.getCode()).isEqualTo("INVALID_CUSTOM_PRICE"));
        verify(movements,never()).save(any());
    }
    @Test void countFrontendPayloadAcceptsCatalogReferenceWithCustomTotal() throws Exception {
        enableOverrides(); product.setUnit("piece"); product.setProductPrice(new BigDecimal("1000"));
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal("3"));
        item.setPrice(new BigDecimal("1000")); item.setCustomLineTotal(new BigDecimal("3600"));
        item.setSaleUnit("STOCK"); item.setSaleQuantity(new BigDecimal("3")); item.setLineTotal(new BigDecimal("3600"));
        api().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts")
                .contentType("application/json").content(new ObjectMapper().writeValueAsString(request)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.grandTotal").value(3600));
    }
    @Test void conflictingCustomUnitPriceAndTotalAreRejected() {
        enableOverrides(); product.setUnit("piece");
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal("3"));
        item.setPrice(new BigDecimal("1200")); item.setCustomLineTotal(new BigDecimal("3500"));
        assertThatThrownBy(() -> service.createReceipt(request,user)).isInstanceOfSatisfying(ReceiptPricingException.class,
                e -> assertThat(e.getCode()).isEqualTo("PRICE_TOTAL_MISMATCH"));
        verify(movements,never()).save(any());
    }
    private org.springframework.test.web.servlet.MockMvc api() {
        return org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                new com.binhlaig.pos.receipt.controller.PosReceiptController(service,accounts,mock(com.binhlaig.pos.shopfeature.ShopFeatureService.class)))
                .setControllerAdvice(new com.binhlaig.pos.common.GlobalExceptionHandler()).build();
    }
    private static final String EXACT_CHECKOUT_JSON = """
        {
          "requestId":"b246c159-4b47-4024-af23-035fe5c026b1",
          "paymentMethod":"CASH", "subtotal":5000, "taxAmount":0,
          "discountPercent":0, "grandTotal":5000, "cashGiven":6000, "changeAmount":1000,
          "items":[{
            "productId":"23", "productName":"အာလူး", "qty":0.5, "price":4500,
            "saleUnit":"KYATTHA", "saleQuantity":50, "customLineTotal":5000,
            "priceOverride":true, "discountPercent":0, "taxable":false, "lineTotal":5000
          }]
        }
        """;
    private void exactProduct() {
        product.setId(23L); product.setProductName("အာလူး"); product.setUnit("ပိသာ");
        product.setProductPrice(new BigDecimal("4500")); product.setProductQuantityAmount(new BigDecimal("1.00"));
        when(products.findByIdAndShopIdForUpdate(23L,10L)).thenReturn(Optional.of(product));
    }
    @Test void exactFrontendJsonDeserializesAndChecksOutAtAuthorizedCustomTotal() throws Exception {
        enableOverrides(); exactProduct();
        var decoded=new ObjectMapper().readValue(EXACT_CHECKOUT_JSON,ReceiptCreateRequest.class).getItems().getFirst();
        assertThat(decoded.getQty()).isEqualByComparingTo("0.50"); assertThat(decoded.getCustomLineTotal()).isEqualByComparingTo("5000");
        assertThat(decoded.getSaleUnit()).isEqualTo("KYATTHA"); assertThat(decoded.getSaleQuantity()).isEqualByComparingTo("50");
        assertThat(decoded.getPriceOverride()).isTrue();
        api().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts")
                .contentType("application/json").content(EXACT_CHECKOUT_JSON))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.grandTotal").value(5000));
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("0.50");
        assertThat(product.getProductPrice()).isEqualByComparingTo("4500");
        verify(receipts).save(argThat(r -> r.getItems().getFirst().getLineTotal().compareTo(new BigDecimal("5000"))==0
                && r.getItems().getFirst().getOriginalUnitPrice().compareTo(new BigDecimal("4500"))==0
                && r.getItems().getFirst().getEffectiveUnitPrice().compareTo(new BigDecimal("10000"))==0));
    }
    @Test void exactFrontendJsonDoesNotAuthorizeItselfThroughOverrideFlag() throws Exception {
        when(accounts.resolve(any())).thenReturn(overrideContext(true,10L,"SUPERMARKET"));
        exactProduct();
        api().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts")
                .contentType("application/json").content(EXACT_CHECKOUT_JSON))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("PRICE_OVERRIDE_NOT_ALLOWED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.transactionOutcome").value("UNKNOWN"));
        // Standalone MVC does not install a transaction proxy; it must not assert rollback.
        verify(movements,never()).save(any());
    }
    @Test void mismatchedSubmittedTotalReportsAuthorizedExpectedAmount() throws Exception {
        enableOverrides(); exactProduct();
        String badJson=EXACT_CHECKOUT_JSON.replace("\"lineTotal\":5000", "\"lineTotal\":2250");
        api().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts")
                .contentType("application/json").content(badJson))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("PRICE_TOTAL_MISMATCH"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.field").value("lineTotal"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.submittedAmount").value(2250))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.expectedAmount").value(5000));
        verify(movements,never()).save(any());
    }
    @Test void missingCustomTotalReproducesCatalogVersusSubmittedTotalMismatch() throws Exception {
        enableOverrides(); exactProduct();
        String missingCustom=EXACT_CHECKOUT_JSON.replace("\"customLineTotal\":5000,", "");
        api().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts")
                .contentType("application/json").content(missingCustom))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("PRICE_TOTAL_MISMATCH"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.expectedAmount").value(2250))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.submittedAmount").value(5000));
        verify(movements,never()).save(any());
    }
    @Test void checkoutApiUsesExistingResponseAndApprovedSellingPrice() throws Exception {
        enableOverrides(); request.getItems().getFirst().setPrice(new BigDecimal("7500"));
        request.setGrandTotal(new BigDecimal("1875")); request.setCashGiven(new BigDecimal("2000")); request.setChangeAmount(new BigDecimal("125"));
        api().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts")
                .contentType("application/json").content(new ObjectMapper().writeValueAsString(request)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.grandTotal").value(1875))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("COMPLETED"));
    }
    @Test void checkoutApiReportsForbiddenBadRequestAndConflict() throws Exception {
        when(accounts.resolve(any())).thenReturn(overrideContext(true,10L,"SUPERMARKET"));
        var mvc=api(); var mapper=new ObjectMapper(); request.getItems().getFirst().setPrice(new BigDecimal("7500"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts").contentType("application/json")
                .content(mapper.writeValueAsString(request))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        request.getItems().getFirst().setPrice(null); request.getItems().getFirst().setQty(BigDecimal.ZERO);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts").contentType("application/json")
                .content(mapper.writeValueAsString(request))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        request.getItems().getFirst().setQty(new BigDecimal("26"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts").contentType("application/json")
                .content(mapper.writeValueAsString(request))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());
        when(accounts.resolve(any())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,"Validated account session required"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pos/receipts").contentType("application/json")
                .content(mapper.writeValueAsString(request))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
    }
}
