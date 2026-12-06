package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.factory.stock.FactoryStockService;
import com.binhlaig.pos.modules.product.*;
import com.binhlaig.pos.receipt.dto.*;
import com.binhlaig.pos.receipt.entity.*;
import com.binhlaig.pos.receipt.repository.PosReceiptRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReceiptVoidTest {
    PosReceiptRepository receipts = mock(PosReceiptRepository.class);
    ProductRepository products = mock(ProductRepository.class);
    FactoryStockService factory = mock(FactoryStockService.class);
    StockRequestService requests = mock(StockRequestService.class);
    StockMovementRepository movements = mock(StockMovementRepository.class);
    StockService stock = new StockService(movements, factory);
    PosReceiptService service = new PosReceiptService(receipts, products, mock(PlanLimitService.class), factory,
            stock, requests, mock(PosPriceOverridePolicy.class));
    Product product;
    PosReceipt receipt;
    AuthenticatedUserInfo actor = AuthenticatedUserInfo.builder().userId(7L).shopId(10L).role("ADMIN").build();
    @BeforeEach void setup() {
        product = Product.builder().id(1L).shopId(10L).productQuantityAmount(new BigDecimal("20")).build();
        stock.initialize(product);
        product.setStockTrackingStartedAt(Instant.parse("2026-01-01T00:00:00Z"));
        stock.sell(product, new BigDecimal("5"), "POS:original:0");
        clearInvocations(movements);
        receipt = PosReceipt.builder().id(128L).receiptNo("POS-00128").shopId(10L).status("COMPLETED")
                .createdAtUtc(Instant.parse("2026-12-06T10:30:00Z")).grandTotal(new BigDecimal("12500"))
                .paymentMethod("CASH").build();
        receipt.addItem(line("1", "0.50"));
        when(receipts.findForVoid("POS-00128",10L)).thenReturn(Optional.of(receipt));
        when(products.findByIdAndShopIdForUpdate(1L,10L)).thenReturn(Optional.of(product));
    }
    PosReceiptItem line(String id, String qty) {
        return PosReceiptItem.builder().productId(id).qty(new BigDecimal(qty))
                .saleQuantity(new BigDecimal("50")).saleUnit("KYATTHA").build();
    }
    void code(String code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ReceiptVoidException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
    }
    @ParameterizedTest @ValueSource(strings={"ADMIN","OWNER"})
    void privilegedActorVoidsPreservingAuditAndOriginalAmounts(String role) {
        actor.setRole(role);
        var result = service.voidReceipt("POS-00128",actor);
        assertThat(result.getStatus()).isEqualTo("VOIDED");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("12500");
        assertThat(result.getPaymentMethod()).isEqualTo("CASH");
        assertThat(result.getCreatedAt()).isEqualTo("2026-12-06T10:30:00Z");
        assertThat(result.getVoidedByUserId()).isEqualTo(7L);
        assertThat(result.getVoidedAt()).isNotNull();
        assertThat(result.getItems()).hasSize(1);
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("15.50");
        assertThat(product.getSoldQuantity()).isEqualByComparingTo("4.50");
        assertThat(product.getTotalStock()).isEqualByComparingTo("20");
        assertThat(product.getOpeningBalance()).isEqualByComparingTo("20");
        assertThat(product.getHistoricalSoldQuantity()).isZero();
        verify(movements).save(argThat(m -> m.getOperation().equals("SALE_REVERSAL")
                && m.getReference().equals("VOID:POS-00128") && m.getQuantityDelta().compareTo(new BigDecimal("0.50"))==0
                && m.getBalanceBefore().compareTo(new BigDecimal("15"))==0 && m.getBalanceAfter().compareTo(new BigDecimal("15.50"))==0));
        var order=inOrder(requests,receipts,products);
        order.verify(requests).lockShop(10L); order.verify(receipts).findForVoid("POS-00128",10L);
        order.verify(products).findByIdAndShopIdForUpdate(1L,10L);
    }
    @ParameterizedTest @ValueSource(strings={"0.05","0.10","0.50","1.25"})
    void decimalStockUsesPersistedQtyNotDisplayQuantity(String qty) {
        receipt.getItems().getFirst().setQty(new BigDecimal(qty));
        service.voidReceipt("POS-00128",actor);
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo(new BigDecimal("15").add(new BigDecimal(qty)));
    }
    @Test void duplicateLinesAggregateAndRetriesAreIdempotent() {
        receipt.addItem(line("1","0.10"));
        service.voidReceipt("POS-00128",actor);
        Instant first=receipt.getVoidedAt();
        service.voidReceipt("POS-00128",actor);
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo("15.60");
        assertThat(receipt.getVoidedAt()).isEqualTo(first);
        verify(movements,times(1)).save(any());
        verify(products,times(1)).findByIdAndShopIdForUpdate(any(),any());
    }
    @ParameterizedTest @ValueSource(strings={"STAFF","CASHIER","SUPER_ADMIN"})
    void insufficientRoleCannotVoid(String role) {
        actor.setRole(role); code("RECEIPT_VOID_FORBIDDEN",()->service.voidReceipt("POS-00128",actor));
        verifyNoInteractions(requests);
    }
    @Test void anonymousCannotVoid() { code("UNAUTHORIZED",()->service.voidReceipt("POS-00128",null)); }
    @Test void crossShopAndMissingReceiptAreNotFound() {
        actor.setShopId(11L); code("RECEIPT_NOT_FOUND",()->service.voidReceipt("POS-00128",actor));
        verifyNoInteractions(products);
    }
    @Test void invalidStatusCannotVoid() {
        receipt.setStatus("PENDING"); code("INVALID_RECEIPT_STATUS",()->service.voidReceipt("POS-00128",actor));
        verifyNoInteractions(products);
    }
    @Test void missingProductFailsBeforeAnyReversal() {
        receipt.addItem(line("2","1"));
        code("STOCK_REVERSAL_FAILED",()->service.voidReceipt("POS-00128",actor));
        verifyNoInteractions(movements); assertThat(receipt.getStatus()).isEqualTo("COMPLETED");
    }
    @ParameterizedTest @ValueSource(strings={"0","-1","0.001"})
    void invalidQuantitiesRejected(String qty) {
        receipt.getItems().getFirst().setQty(new BigDecimal(qty));
        code("INVALID_REVERSAL_QUANTITY",()->service.voidReceipt("POS-00128",actor)); verifyNoInteractions(movements);
    }
    @Test void factoryMappingsRejectEntireReceipt() {
        when(factory.mapped(product)).thenReturn(true);
        code("FACTORY_REVERSAL_NOT_SUPPORTED",()->service.voidReceipt("POS-00128",actor)); verifyNoInteractions(movements);
    }
    @Test void removedFactoryMappingStillProtectedByHistoricalLedger() {
        when(factory.hasFactorySaleHistory(product)).thenReturn(true);
        code("FACTORY_REVERSAL_NOT_SUPPORTED",()->service.voidReceipt("POS-00128",actor)); verifyNoInteractions(movements);
    }
    @Test void closedPeriodRejectedBeforeInventory() {
        doThrow(new ReceiptVoidException(org.springframework.http.HttpStatus.CONFLICT,"ACCOUNTING_PERIOD_CLOSED","Closed period"))
                .when(factory).assertReceiptVoidAllowed(receipt);
        code("ACCOUNTING_PERIOD_CLOSED",()->service.voidReceipt("POS-00128",actor)); verifyNoInteractions(products,movements);
    }
    @Test void legacySalesCannotReducePostMigrationSoldQuantity() {
        receipt.setCreatedAtUtc(null);
        code("STOCK_REVERSAL_FAILED",()->service.voidReceipt("POS-00128",actor)); verifyNoInteractions(movements);
    }
    @Test void inconsistentSoldAccountingFailsSafely() {
        product.setSoldQuantity(BigDecimal.ZERO);
        code("STOCK_REVERSAL_FAILED",()->service.voidReceipt("POS-00128",actor)); verifyNoInteractions(movements);
    }
    @Test void checkoutReplayCannotReportVoidedReceiptAsSuccess() {
        receipt.setStatus("VOIDED");
        when(receipts.findByReceiptNoAndShopId("POS-00128",10L)).thenReturn(Optional.of(receipt));
        when(requests.execute(any(),any(),any(),any(),any(),any())).thenReturn(
                ReceiptResponse.builder().receiptNo("POS-00128").status("COMPLETED").build());
        code("RECEIPT_ALREADY_VOIDED",()->service.createReceipt(ReceiptCreateRequest.builder().requestId("original").build(),actor));
        verifyNoInteractions(movements);
    }
    @Test void historyStillContainsVoidedReceipts() {
        receipt.setStatus("VOIDED");
        when(receipts.findByShopIdOrderByCreatedAtDesc(10L)).thenReturn(List.of(receipt));
        when(receipts.findByShopIdAndCreatedByUserIdOrderByCreatedAtDesc(10L,7L)).thenReturn(List.of(receipt));
        when(receipts.findByReceiptNoAndShopId("POS-00128",10L)).thenReturn(Optional.of(receipt));
        assertThat(service.getShopReceipts(actor).getFirst().getStatus()).isEqualTo("VOIDED");
        assertThat(service.getMyReceipts(actor).getFirst().getStatus()).isEqualTo("VOIDED");
        assertThat(service.getReceiptByNo("POS-00128",actor).getItems()).hasSize(1);
    }
}
