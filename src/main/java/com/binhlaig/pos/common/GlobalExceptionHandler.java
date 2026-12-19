package com.binhlaig.pos.common;

import com.binhlaig.pos.shopfeature.FeatureDisabledException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.OffsetDateTime;
import java.util.*;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {
    @ExceptionHandler(com.binhlaig.pos.face.exception.FaceException.class)
    public ResponseEntity<?> handleFace(com.binhlaig.pos.face.exception.FaceException ex, HttpServletRequest request) {
        return error(HttpStatus.valueOf(ex.getStatusCode().value()), ex.getCode().name(), ex.getReason(), request);
    }

    @ExceptionHandler(com.binhlaig.pos.notes.NoteException.class)
    public ResponseEntity<?> handleNote(com.binhlaig.pos.notes.NoteException ex,HttpServletRequest request) {
        return error(HttpStatus.valueOf(ex.getStatusCode().value()),ex.getCode(),ex.getReason(),request);
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<?> handleUploadSize(org.springframework.web.multipart.MaxUploadSizeExceededException ex,HttpServletRequest request) {
        if (com.binhlaig.pos.notes.share.NotePublicPaths.publicPost(request))
            return error(HttpStatus.PAYLOAD_TOO_LARGE,"IMAGE_TOO_LARGE","Image or request exceeds the size limit.",request);
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request))
            return error(HttpStatus.PAYLOAD_TOO_LARGE,"IMAGE_TOO_LARGE","Image exceeds the upload size limit.",request);
        return error(HttpStatus.BAD_REQUEST,"INVALID_PRODUCT_IMAGE","Uploaded image exceeds the permitted size",request);
    }
    @ExceptionHandler(org.springframework.web.multipart.MultipartException.class)
    public ResponseEntity<?> handleMultipart(org.springframework.web.multipart.MultipartException ex, HttpServletRequest request) {
        if (com.binhlaig.pos.notes.share.NotePublicPaths.publicPost(request))
            return error(HttpStatus.BAD_REQUEST,"INVALID_IMAGE","Invalid multipart image request.",request);
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request))
            return error(HttpStatus.BAD_REQUEST,"INVALID_IMAGE","Invalid multipart image request.",request);
        return error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","Invalid multipart request",request);
    }

    @ExceptionHandler(org.springframework.web.multipart.support.MissingServletRequestPartException.class)
    public ResponseEntity<?> handleMissingPart(org.springframework.web.multipart.support.MissingServletRequestPartException ex, HttpServletRequest request) {
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request))
            return error(HttpStatus.BAD_REQUEST,"INVALID_IMAGE","Upload exactly one file per request.",request);
        return error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","Missing multipart field",request);
    }

    @ExceptionHandler(com.binhlaig.pos.modules.productcategory.CatalogException.class)
    public ResponseEntity<?> handleCatalog(com.binhlaig.pos.modules.productcategory.CatalogException ex,HttpServletRequest request) {
        return error(HttpStatus.valueOf(ex.getStatusCode().value()),ex.getCode(),ex.getReason(),request);
    }

    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<?> handleDataIntegrity(org.springframework.dao.DataIntegrityViolationException ex,HttpServletRequest request) {
        if(request.getRequestURI().startsWith(request.getContextPath()+"/api/products")) {
            for(Throwable cause=ex;cause!=null;cause=cause.getCause())
                if(cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
                    return error(HttpStatus.CONFLICT,"PRODUCT_IDENTITY_CONFLICT","Product identity conflicts with an existing record",request);
            return error(HttpStatus.BAD_REQUEST,"INVALID_PRODUCT_DATA","Product data violates required constraints",request);
        }
        return handleRuntime(ex,request);
    }

    @ExceptionHandler(com.binhlaig.pos.modules.purchase.PurchaseException.class)
    public ResponseEntity<?> handlePurchase(com.binhlaig.pos.modules.purchase.PurchaseException ex, HttpServletRequest request) {
        return error(HttpStatus.valueOf(ex.getStatusCode().value()), ex.getCode(), ex.getReason(), request);
    }

    @ExceptionHandler(com.binhlaig.pos.receipt.service.ReceiptPricingException.class)
    public ResponseEntity<?> handleReceiptPricing(com.binhlaig.pos.receipt.service.ReceiptPricingException ex, HttpServletRequest request) {
        var response = error(HttpStatus.valueOf(ex.getStatusCode().value()), ex.getCode(), ex.getReason(), request);
        response.getBody().put("code", ex.getCode());
        if (ex.getPermissionReason() != null) response.getBody().put("permissionReason", ex.getPermissionReason());
        if (ex.getField() != null) {
            response.getBody().put("field", ex.getField());
            response.getBody().put("submittedAmount", ex.getSubmittedAmount());
            response.getBody().put("expectedAmount", ex.getExpectedAmount());
        }
        if (isCheckout(request)) {
            response.getBody().put("checkoutOutcome", ex.isRollbackConfirmed() ? "REJECTED" : "UNKNOWN");
            response.getBody().put("transactionOutcome", ex.isRollbackConfirmed() ? "ROLLED_BACK" : "UNKNOWN");
            response.getBody().put("confirmedRejection", ex.isRollbackConfirmed());
        }
        return response;
    }

    @ExceptionHandler(com.binhlaig.pos.receipt.service.ReceiptVoidException.class)
    public ResponseEntity<?> handleReceiptVoid(com.binhlaig.pos.receipt.service.ReceiptVoidException ex, HttpServletRequest request) {
        var response = error(HttpStatus.valueOf(ex.getStatusCode().value()), ex.getCode(), ex.getReason(), request);
        response.getBody().put("code", ex.getCode());
        response.getBody().put("status", ex.getStatusCode().value());
        return response;
    }

    @ExceptionHandler(FeatureDisabledException.class)
    public ResponseEntity<?> handleFeatureDisabled(FeatureDisabledException ex, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FEATURE_DISABLED", "This feature is disabled for your shop plan.", request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<?> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst().map(this::validationMessage).orElse("Validation error");
        var response = error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message, request);
        // Add field context without exposing rejected values or changing the existing envelope.
        response.getBody().put("fieldErrors", ex.getBindingResult().getFieldErrors().stream()
                .map(field -> Map.of("field", field.getField(), "message",
                        validationMessage(field)))
                .toList());
        return response;
    }
    private String validationMessage(org.springframework.validation.FieldError field) {
        return field.isBindingFailure() ? "Invalid value" : Objects.requireNonNullElse(field.getDefaultMessage(),"Invalid value");
    }

    @ExceptionHandler({PessimisticLockingFailureException.class, ObjectOptimisticLockingFailureException.class})
    public ResponseEntity<?> handleConcurrentUpdate(Exception ex, HttpServletRequest request) {
        if (isNote(request)) return error(HttpStatus.CONFLICT,"NOTE_VERSION_CONFLICT","This note was updated on another device.",request);
        if (isCheckout(request)) return uncertainCheckout(HttpStatus.CONFLICT, "CONCURRENT_UPDATE", request);
        return error(HttpStatus.CONFLICT, "CONCURRENT_UPDATE",
                "The order changed concurrently; refresh it before retrying", request);
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<?> handleAccessDenied(org.springframework.security.access.AccessDeniedException ex, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Insufficient permissions", request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> handleBadRequest(IllegalArgumentException ex, HttpServletRequest request) {
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"IMAGE_STORAGE_ERROR","Unable to access private image storage.",request);
        if (isNote(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"NOTE_INTERNAL_ERROR","Unable to complete note request.",request);
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", safeMessage(ex), request);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<?> handleConflict(IllegalStateException ex, HttpServletRequest request) {
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"IMAGE_STORAGE_ERROR","Unable to access private image storage.",request);
        if (isNote(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"NOTE_INTERNAL_ERROR","Unable to complete note request.",request);
        return error(HttpStatus.CONFLICT, "CONFLICT", safeMessage(ex), request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<?> handleNoResource(NoResourceFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found", request);
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<?> handleRuntime(RuntimeException ex, HttpServletRequest request) {
        if (com.binhlaig.pos.notes.share.NotePublicPaths.sensitive(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"PUBLIC_NOTE_SUBMISSION_FAILED","Unable to process note submission.",request);
        if (isNote(request) && (ex instanceof org.springframework.dao.OptimisticLockingFailureException
                || ex instanceof jakarta.persistence.OptimisticLockException))
            return error(HttpStatus.CONFLICT,"NOTE_VERSION_CONFLICT","This note was updated on another device.",request);
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"IMAGE_STORAGE_ERROR","Unable to access private image storage.",request);
        if (isNote(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"NOTE_INTERNAL_ERROR","Unable to complete note request.",request);
        log.warn("Request failed: path={}", request.getRequestURI(), ex);
        if(isCatalog(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"INTERNAL_SERVER_ERROR","Unexpected catalog operation failure",request);
        if (isPurchase(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR", "Unexpected purchase operation failure", request);
        if (isCheckout(request)) return uncertainCheckout(HttpStatus.SERVICE_UNAVAILABLE, "CHECKOUT_OUTCOME_UNKNOWN", request);
        if ("DELETE".equals(request.getMethod()) && request.getRequestURI().contains("/api/pos/receipts/"))
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR", "Unable to cancel receipt", request);
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", safeMessage(ex), request);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> handleResponseStatus(ResponseStatusException ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        HttpStatus resolved = status == null ? HttpStatus.INTERNAL_SERVER_ERROR : status;
        return error(resolved, resolved.name(), ex.getReason() == null ? resolved.getReasonPhrase() : ex.getReason(), request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> handleAny(Exception ex, HttpServletRequest request) {
        if (com.binhlaig.pos.notes.share.NotePublicPaths.sensitive(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"PUBLIC_NOTE_SUBMISSION_FAILED","Unable to process note submission.",request);
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"IMAGE_STORAGE_ERROR","Unable to access private image storage.",request);
        if (isNote(request)) return error(HttpStatus.INTERNAL_SERVER_ERROR,"NOTE_INTERNAL_ERROR","Unable to complete note request.",request);
        log.error("Unhandled request failure: path={}", request.getRequestURI(), ex);
        if (isCheckout(request)) return uncertainCheckout(HttpStatus.SERVICE_UNAVAILABLE, "CHECKOUT_OUTCOME_UNKNOWN", request);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR", "Unexpected server error", request);
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String error, String message, HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", OffsetDateTime.now(java.time.ZoneOffset.UTC).toString());
        body.put("status", status.value());
        body.put("code", error);
        body.put("error", error);
        body.put("message", message);
        body.put("path", request.getRequestURI());
        return ResponseEntity.status(status).body(body);
    }

    private String safeMessage(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? "Request failed" : message;
    }

    private boolean isNote(HttpServletRequest request) { return com.binhlaig.pos.notes.NoteSecurity.isNotes(request); }

    private boolean isCheckout(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && (request.getContextPath() + "/api/pos/receipts").equals(request.getRequestURI());
    }

    private boolean isPurchase(HttpServletRequest request) {
        String path=request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/api/purchases") || path.startsWith("/api/suppliers");
    }
    private boolean isCatalog(HttpServletRequest request) {
        String path=request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/api/product-categories") || path.startsWith("/api/product-masters");
    }

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.HttpMediaTypeNotSupportedException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    public ResponseEntity<?> handleMalformedRequest(Exception ex, HttpServletRequest request) {
        if (com.binhlaig.pos.notes.NoteSecurity.isImages(request)) return error(HttpStatus.BAD_REQUEST,"INVALID_IMAGE","Invalid image request.",request);
        if (isNote(request)) return error(HttpStatus.BAD_REQUEST,"NOTE_INVALID_REQUEST","Malformed JSON or invalid request parameter",request);
        return error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST",ex instanceof org.springframework.web.HttpMediaTypeNotSupportedException
                ? "Unsupported request content type" : "Malformed JSON or invalid request parameter",request);
    }

    private ResponseEntity<?> uncertainCheckout(HttpStatus status, String code, HttpServletRequest request) {
        var response = error(status, code,
                "Checkout outcome could not be confirmed. Retry with the same requestId and unchanged payload.", request);
        response.getBody().put("code", code);
        response.getBody().put("checkoutOutcome", "UNKNOWN");
        response.getBody().put("transactionOutcome", "UNKNOWN");
        return response;
    }
}
