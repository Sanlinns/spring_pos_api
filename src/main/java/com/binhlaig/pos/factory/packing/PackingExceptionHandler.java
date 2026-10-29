package com.binhlaig.pos.factory.packing;

import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestControllerAdvice(assignableTypes=PackingController.class) @Order(-30)
public class PackingExceptionHandler {
 private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(PackingExceptionHandler.class);
 @ExceptionHandler(Exception.class) ResponseEntity<?> unexpected(Exception e){log.error("Packing operation failed",e);return ResponseEntity.internalServerError().body(Map.of("code","INTERNAL_ERROR","message","Packing operation failed"));}
 @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class) ResponseEntity<?> validation(Exception e){return ResponseEntity.badRequest().body(Map.of("code","INVALID_REQUEST","message","Complete product identity and Production versions required"));}
 @ExceptionHandler(org.springframework.dao.DataAccessException.class) ResponseEntity<?> database(Exception e){return ResponseEntity.internalServerError().body(Map.of("code","INTERNAL_ERROR","message","Database operation failed"));}
 @ExceptionHandler(PackingService.Conflict.class) ResponseEntity<?> conflict(PackingService.Conflict e){return ResponseEntity.status(409).body(Map.of("code",e.code,"details",e.details));}
 @ExceptionHandler(DataIntegrityViolationException.class) ResponseEntity<?> duplicate(DataIntegrityViolationException e){return ResponseEntity.status(409).body(Map.of("code","CONSTRAINT_CONFLICT","message","Customer code already exists or referenced identity conflicts"));}
 @ExceptionHandler({IllegalArgumentException.class,HttpMessageNotReadableException.class,MissingRequestHeaderException.class,MethodArgumentTypeMismatchException.class}) ResponseEntity<?> invalid(Exception e){return ResponseEntity.badRequest().body(Map.of("code","INVALID_REQUEST","message",e.getMessage()==null?"Invalid request":e.getMessage()));}
 @ExceptionHandler(ResponseStatusException.class) ResponseEntity<?> status(ResponseStatusException e){return ResponseEntity.status(e.getStatusCode()).body(Map.of("code",e.getStatusCode().toString(),"message",e.getReason()==null?"Request rejected":e.getReason()));}
}
