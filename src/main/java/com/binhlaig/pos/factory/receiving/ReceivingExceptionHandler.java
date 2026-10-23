package com.binhlaig.pos.factory.receiving;
import com.binhlaig.pos.factory.costing.CostingController;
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
@RestControllerAdvice(assignableTypes={ReceivingController.class,CostingController.class,com.binhlaig.pos.factory.production.ProductionController.class}) @Order(-20)
public class ReceivingExceptionHandler {
 @ExceptionHandler(DataIntegrityViolationException.class)
 ResponseEntity<?> constraint(Exception e,HttpServletRequest r) {return error(HttpStatus.CONFLICT,"Referenced Costing history cannot be deleted, or receiving/location identity already exists or changed; reload and retry",r);}
 @ExceptionHandler({HttpMessageNotReadableException.class,MissingRequestHeaderException.class,MethodArgumentTypeMismatchException.class})
 ResponseEntity<?> invalid(Exception e,HttpServletRequest r) {return error(HttpStatus.BAD_REQUEST,"Invalid request fields or missing Idempotency-Key",r);}
 private ResponseEntity<?> error(HttpStatus status,String message,HttpServletRequest r) {return ResponseEntity.status(status).body(Map.of("timestamp",Instant.now().toString(),"error",status.name(),"message",message,"path",r.getRequestURI()));}
}
