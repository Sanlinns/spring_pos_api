package com.binhlaig.pos.modules.product;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.Instant;

@Service @RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class StockService {
    private final StockMovementRepository movements;
    private final com.binhlaig.pos.factory.stock.FactoryStockService factoryStock;

    public void initialize(Product product) {
        BigDecimal opening = productQuantity(product, product.getProductQuantityAmount());
        if (opening.signum() < 0) throw bad("Opening stock cannot be negative");
        product.setOpeningBalance(opening);
        product.setTotalStock(opening);
        product.setSoldQuantity(BigDecimal.ZERO);
        product.setStockCorrection(BigDecimal.ZERO);
        product.setHistoricalSoldQuantity(BigDecimal.ZERO);
        product.setStockTrackingStartedAt(Instant.now());
        product.setStockTrackingBasis("FROM_CREATION");
    }

    public void recordOpening(Product product) {
        record(product, "OPENING_BALANCE", BigDecimal.ZERO, product.getOpeningBalance(), "OPENING", null);
    }

    // Call only with a product locked by findByIdAndShopIdForUpdate in the caller transaction.
    public void add(Product product, BigDecimal amount, String reference, String reason) {
        rejectFactoryQuantityEdit(product);
        amount = productQuantity(product, amount);
        if (amount.signum() <= 0) throw bad("ADD_STOCK quantity must be positive");
        BigDecimal before = product.getProductQuantityAmount();
        checkRemaining(before.add(amount));
        product.setTotalStock(product.getTotalStock().add(amount));
        product.setProductQuantityAmount(before.add(amount));
        // Unpriced manual replenishment makes the combined inventory valuation unknown.
        product.setAverageInventoryCost(null);
        record(product, "ADD_STOCK", before, amount, reference, reason);
    }

    /** Caller owns the shop advisory lock and product row lock in the purchase transaction. */
    public void receivePurchase(Product product, BigDecimal amount, BigDecimal unitCost, Long shopId,
                                Long purchaseId, Long actorId, java.util.UUID requestId) {
        rejectFactoryQuantityEdit(product);
        if(!shopId.equals(product.getShopId())) throw bad("Product not found in this shop");
        amount=productQuantity(product, amount);
        if(amount.signum()<=0) throw bad("Purchase quantity must be positive");
        BigDecimal before=product.getProductQuantityAmount();
        checkRemaining(before.add(amount));
        product.setTotalStock(product.getTotalStock().add(amount));
        product.setProductQuantityAmount(before.add(amount));
        StockMovement movement=new StockMovement();
        movement.setProductId(product.getId()); movement.setShopId(shopId); movement.setPurchaseId(purchaseId);
        movement.setOperation("PURCHASE_IN"); movement.setQuantityDelta(amount);
        movement.setBalanceBefore(before); movement.setBalanceAfter(before.add(amount));
        movement.setUnitCost(unitCost); movement.setCreatedBy(actorId); movement.setRequestId(requestId);
        movement.setReference("PURCHASE:"+purchaseId); movements.save(movement);
    }

    /** Return interchangeable stock at the current moving average; historical sale costs remain frozen. */
    public void returnPurchase(Product product, BigDecimal amount, Long shopId, Long purchaseId,
                               Long returnId, Long actorId, java.util.UUID requestId, String reason) {
        rejectFactoryQuantityEdit(product);
        amount=productQuantity(product, amount);
        if(!shopId.equals(product.getShopId()) || amount.signum()<=0 || product.getAverageInventoryCost()==null)
            throw bad("Return requires shop stock with known inventory cost");
        BigDecimal before=product.getProductQuantityAmount();
        checkRemaining(before.subtract(amount));
        if(product.getTotalStock().subtract(product.getSoldQuantity()).add(product.getStockCorrection()).compareTo(before)!=0
                || product.getTotalStock().subtract(amount).compareTo(product.getOpeningBalance())<0)
            throw bad("Stock accounting requires reconciliation before return");
        product.setTotalStock(product.getTotalStock().subtract(amount));
        product.setProductQuantityAmount(before.subtract(amount));
        StockMovement movement=new StockMovement();
        movement.setProductId(product.getId()); movement.setShopId(shopId); movement.setPurchaseId(purchaseId);
        movement.setOperation("PURCHASE_RETURN"); movement.setQuantityDelta(amount.negate());
        movement.setBalanceBefore(before); movement.setBalanceAfter(before.subtract(amount));
        movement.setUnitCost(product.getAverageInventoryCost()); movement.setCreatedBy(actorId); movement.setRequestId(requestId);
        movement.setPurchaseReturnId(returnId);
        movement.setReference("PURCHASE_RETURN:"+returnId); movement.setReason(reason); movements.save(movement);
    }

    public void correct(Product product, BigDecimal delta, String reference, String reason) {
        rejectFactoryQuantityEdit(product);
        delta = productQuantity(product, delta);
        if (delta.signum() == 0 || reason == null || reason.isBlank())
            throw bad("STOCK_CORRECTION requires a nonzero signed quantity and reason");
        BigDecimal before = product.getProductQuantityAmount();
        checkRemaining(before.add(delta));
        product.setStockCorrection(product.getStockCorrection().add(delta));
        product.setProductQuantityAmount(before.add(delta));
        if(delta.signum()>0) product.setAverageInventoryCost(null);
        record(product, "STOCK_CORRECTION", before, delta, reference, reason);
    }

    public void sell(Product product, BigDecimal amount, String reference) {
        if (factoryStock.sell(product, amount, reference)) return;
        amount = productQuantity(product, amount);
        if (amount.signum() <= 0) throw bad("Sale quantity must be positive");
        BigDecimal before = product.getProductQuantityAmount();
        checkRemaining(before.subtract(amount));
        product.setSoldQuantity(product.getSoldQuantity().add(amount));
        product.setProductQuantityAmount(before.subtract(amount));
        record(product, "SALE", before, amount.negate(), reference, null);
    }

    /** Caller holds the shop advisory lock and the product write lock. */
    public void reverseSale(Product product, BigDecimal amount, String reference, String reason) {
        if (factoryStock.mapped(product))
            throw reversal("FACTORY_REVERSAL_NOT_SUPPORTED", "Factory stock reversal requires warehouse reconciliation");
        try { quantity(amount); }
        catch (ResponseStatusException invalid) { throw reversal("INVALID_REVERSAL_QUANTITY", "Invalid stock reversal quantity"); }
        if (amount.signum() <= 0) throw reversal("INVALID_REVERSAL_QUANTITY", "Stock reversal quantity must be positive");
        if (reference == null || reference.isBlank() || reference.length() > 160 || reason == null || reason.isBlank() || reason.length() > 500)
            throw reversal("STOCK_REVERSAL_FAILED", "Valid reversal reference and reason required");
        BigDecimal before = product.getProductQuantityAmount();
        if (product.getDeletedAt() != null || before == null || product.getTotalStock() == null
                || product.getSoldQuantity() == null || product.getStockCorrection() == null
                || product.getOpeningBalance() == null || product.getHistoricalSoldQuantity() == null
                || product.getOpeningBalance().signum() < 0 || product.getTotalStock().compareTo(product.getOpeningBalance()) < 0
                || product.getHistoricalSoldQuantity().signum() < 0 || before.signum() < 0
                || product.getSoldQuantity().compareTo(amount) < 0
                || product.getTotalStock().subtract(product.getSoldQuantity()).add(product.getStockCorrection()).compareTo(before) != 0)
            throw reversal("STOCK_REVERSAL_FAILED", "Stock accounting is inconsistent; manual reconciliation required");
        try { checkRemaining(before.add(amount)); }
        catch (ResponseStatusException invalid) { throw reversal("STOCK_REVERSAL_FAILED", "Restored stock exceeds supported quantity"); }
        product.setSoldQuantity(product.getSoldQuantity().subtract(amount));
        product.setProductQuantityAmount(before.add(amount));
        // The historical receipt may have a different cost from today's average.
        // Require reviewed revaluation instead of inventing the restored inventory value.
        product.setAverageInventoryCost(null);
        record(product, "SALE_REVERSAL", before, amount, reference, reason);
    }

    private com.binhlaig.pos.receipt.service.ReceiptVoidException reversal(String code, String message) {
        return new com.binhlaig.pos.receipt.service.ReceiptVoidException(HttpStatus.CONFLICT, code, message);
    }

    private void rejectFactoryQuantityEdit(Product product) {
        if(factoryStock.mapped(product)) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Factory stock is maintained by its warehouse ledger; product quantity edits cannot adjust it");
    }

    private void record(Product product, String operation, BigDecimal before,
                        BigDecimal delta, String reference, String reason) {
        StockMovement movement = new StockMovement();
        movement.setProductId(product.getId());
        movement.setOperation(operation);
        movement.setQuantityDelta(delta);
        movement.setBalanceBefore(before);
        movement.setBalanceAfter(before.add(delta));
        movement.setReference(reference);
        movement.setReason(reason);
        movements.save(movement);
    }

    private BigDecimal productQuantity(Product product, BigDecimal value) {
        try { return QuantityPolicy.quantity(value, product.getUnit()); }
        catch(IllegalArgumentException invalid) { throw bad(invalid.getMessage()); }
    }
    private BigDecimal quantity(BigDecimal value) {
        try { return QuantityPolicy.quantity(value); }
        catch(IllegalArgumentException invalid) { throw bad(invalid.getMessage()); }
    }

    private void checkRemaining(BigDecimal remaining) {
        quantity(remaining);
        if (remaining.signum() < 0) throw bad("Insufficient stock");
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
