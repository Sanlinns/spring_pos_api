package com.binhlaig.pos.receipt.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class ReceiptPricingException extends ResponseStatusException {
    private final String code;
    private String permissionReason;
    private boolean rollbackConfirmed;
    private String field;
    private java.math.BigDecimal submittedAmount;
    private java.math.BigDecimal expectedAmount;
    public ReceiptPricingException(HttpStatus status, String code, String message) {
        super(status, message);
        this.code = code;
    }
    public String getCode() { return code; }
    public String getPermissionReason() { return permissionReason; }
    void setPermissionReason(String reason) { this.permissionReason = reason; }
    public boolean isRollbackConfirmed() { return rollbackConfirmed; }
    public String getField() { return field; }
    public java.math.BigDecimal getSubmittedAmount() { return submittedAmount; }
    public java.math.BigDecimal getExpectedAmount() { return expectedAmount; }

    /** Called inside the checkout transaction, before the exception crosses its Spring proxy. */
    public void observeTransactionCompletion() {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                && org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCompletion(int status) {
                            rollbackConfirmed = status == STATUS_ROLLED_BACK;
                        }
                    });
        }
    }

    public static ReceiptPricingException totalMismatch(String field, java.math.BigDecimal supplied, java.math.BigDecimal expected) {
        var error = new ReceiptPricingException(HttpStatus.CONFLICT, "PRICE_TOTAL_MISMATCH",
                "Submitted " + field + " does not match the authorized amount");
        error.field = field;
        error.submittedAmount = supplied;
        error.expectedAmount = expected;
        return error;
    }
}
