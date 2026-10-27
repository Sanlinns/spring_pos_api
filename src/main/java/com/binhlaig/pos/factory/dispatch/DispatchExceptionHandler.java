package com.binhlaig.pos.factory.dispatch;

import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestControllerAdvice(assignableTypes=DispatchController.class) @Order(-30)
public class DispatchExceptionHandler {
    @ExceptionHandler(DispatchService.Conflict.class)
    ResponseEntity<?> conflict(DispatchService.Conflict e) {
        return ResponseEntity.status(409).body(Map.of("code",e.code,"details",e.details));
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<?> constraint(DataIntegrityViolationException e) {
        return ResponseEntity.status(409).body(Map.of("code","DISPATCH_CONSTRAINT_CONFLICT","message","Dispatch or stock changed; reload source and retry"));
    }
    @ExceptionHandler({IllegalArgumentException.class,HttpMessageNotReadableException.class,MissingRequestHeaderException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> invalid(Exception e) {
        return ResponseEntity.badRequest().body(Map.of("code","INVALID_REQUEST","message",e.getMessage()==null?"Invalid request":e.getMessage()));
    }
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("code",e.getStatusCode().toString(),"message",e.getReason()==null?"Request rejected":e.getReason()));
    }
}
