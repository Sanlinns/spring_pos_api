package com.binhlaig.pos.factory.rawmaterial;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.time.Instant;
import java.util.Map;

@RestControllerAdvice(assignableTypes={RawMaterialController.class,RawReceivingBatchController.class}) @Order(-20)
public class RawMaterialExceptionHandler {
 @ExceptionHandler(DataIntegrityViolationException.class)
 ResponseEntity<?> conflict(Exception e,HttpServletRequest r) {return error(HttpStatus.CONFLICT,"Raw inventory identity already exists or referenced history changed; reload and retry",r);}
 @ExceptionHandler({HttpMessageNotReadableException.class,MissingRequestHeaderException.class,MethodArgumentTypeMismatchException.class})
 ResponseEntity<?> invalid(Exception e,HttpServletRequest r) {return error(HttpStatus.BAD_REQUEST,"Invalid request fields or missing Idempotency-Key",r);}
 private ResponseEntity<?> error(HttpStatus status,String message,HttpServletRequest r) {return ResponseEntity.status(status).body(Map.of("timestamp",Instant.now().toString(),"error",status.name(),"message",message,"path",r.getRequestURI()));}
}
