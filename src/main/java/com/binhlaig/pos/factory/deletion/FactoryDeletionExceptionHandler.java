package com.binhlaig.pos.factory.deletion;

import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestControllerAdvice(assignableTypes=FactoryDeletionController.class) @Order(-40)
public class FactoryDeletionExceptionHandler {
 @ExceptionHandler(FactoryDeletionService.Failure.class) ResponseEntity<?> failure(FactoryDeletionService.Failure e){return ResponseEntity.status(e.getStatusCode()).body(Map.of("code",e.code,"message",e.getReason()));}
 @ExceptionHandler(ResponseStatusException.class) ResponseEntity<?> status(ResponseStatusException e){return ResponseEntity.status(e.getStatusCode()).body(Map.of("code",e.getStatusCode().toString(),"message",e.getReason()==null?"Request rejected":e.getReason()));}
 @ExceptionHandler({IllegalArgumentException.class,org.springframework.web.bind.MethodArgumentNotValidException.class,org.springframework.http.converter.HttpMessageNotReadableException.class,org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class}) ResponseEntity<?> invalid(Exception e){return ResponseEntity.badRequest().body(Map.of("code","INVALID_REQUEST","message","Check module, identity, version and request fields"));}
 @ExceptionHandler(Exception.class) ResponseEntity<?> unexpected(Exception e){org.slf4j.LoggerFactory.getLogger(getClass()).error("Factory deletion failed",e);return ResponseEntity.internalServerError().body(Map.of("code","INTERNAL_ERROR","message","Factory deletion could not be completed"));}
}
