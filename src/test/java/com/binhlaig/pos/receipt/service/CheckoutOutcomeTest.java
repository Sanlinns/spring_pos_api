package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.common.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

class CheckoutOutcomeTest {
    private final GlobalExceptionHandler errors=new GlobalExceptionHandler();
    private MockHttpServletRequest checkout() { return new MockHttpServletRequest("POST","/api/pos/receipts"); }
    private AbstractPlatformTransactionManager manager(boolean rollbackFails) {
        return new AbstractPlatformTransactionManager() {
            @Override protected Object doGetTransaction() { return new Object(); }
            @Override protected void doBegin(Object transaction,TransactionDefinition definition) {}
            @Override protected void doCommit(DefaultTransactionStatus status) {}
            @Override protected void doRollback(DefaultTransactionStatus status) {
                if(rollbackFails) throw new TransactionSystemException("private database diagnostics");
            }
        };
    }
    @Test void onlyCompletedRollbackConfirmsRejection() {
        var rejection=new ReceiptPricingException(HttpStatus.FORBIDDEN,"PRICE_OVERRIDE_NOT_ALLOWED","Permission required");
        assertThatThrownBy(() -> new TransactionTemplate(manager(false)).execute(tx -> {
            rejection.observeTransactionCompletion(); throw rejection;
        })).isSameAs(rejection);
        assertThat(rejection.isRollbackConfirmed()).isTrue();
        var response=errors.handleReceiptPricing(rejection,checkout());
        assertThat(response.getBody().toString()).contains("checkoutOutcome=REJECTED","transactionOutcome=ROLLED_BACK");
    }
    @Test void failedRollbackNeverClaimsConfirmedRejection() {
        var rejection=new ReceiptPricingException(HttpStatus.BAD_REQUEST,"INVALID_CUSTOM_PRICE","Invalid custom price");
        var failure=catchThrowable(() -> new TransactionTemplate(manager(true)).execute(tx -> {
            rejection.observeTransactionCompletion(); throw rejection;
        }));
        assertThat(failure).isInstanceOf(TransactionSystemException.class);
        assertThat(rejection.isRollbackConfirmed()).isFalse();
        var response=errors.handleRuntime((RuntimeException)failure,checkout());
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().toString()).contains("CHECKOUT_OUTCOME_UNKNOWN","transactionOutcome=UNKNOWN")
                .doesNotContain("ROLLED_BACK","private database diagnostics");
    }
    @Test void absentTransactionAndSwallowedRejectionRemainUnconfirmed() {
        var rejection=new ReceiptPricingException(HttpStatus.BAD_REQUEST,"INVALID_CUSTOM_PRICE","Invalid custom price");
        rejection.observeTransactionCompletion(); assertThat(rejection.isRollbackConfirmed()).isFalse();
        new TransactionTemplate(manager(false)).executeWithoutResult(tx -> rejection.observeTransactionCompletion());
        assertThat(rejection.isRollbackConfirmed()).isFalse();
        assertThat(errors.handleReceiptPricing(rejection,checkout()).getBody().toString())
                .contains("checkoutOutcome=UNKNOWN","transactionOutcome=UNKNOWN").doesNotContain("ROLLED_BACK");
    }
    @Test void uncertainFailureAdvicePreservesRetryIdentity() {
        var response=errors.handleRuntime(new TransactionSystemException("connection lost during commit"),checkout());
        assertThat(response.getBody().toString()).contains("same requestId and unchanged payload","checkoutOutcome=UNKNOWN");
        var other=new MockHttpServletRequest("GET","/unrelated");
        assertThat(errors.handleRuntime(new RuntimeException("Other failure"),other).getStatusCode().value()).isEqualTo(400);
    }
}
