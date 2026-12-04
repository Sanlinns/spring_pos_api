package com.binhlaig.pos.modules.sheet.exception;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.dao.OptimisticLockingFailureException;
import jakarta.persistence.OptimisticLockException;
import java.time.Instant;
import java.util.Map;
@RestControllerAdvice(basePackages="com.binhlaig.pos.modules.sheet") @Order(Ordered.HIGHEST_PRECEDENCE)
public class WorkbookExceptionHandler {
 public static Map<String,Object> body(int status,String message,String path) {var result=new java.util.LinkedHashMap<String,Object>(Map.of("timestamp",Instant.now().toString(),"error",HttpStatus.valueOf(status).name(),"message",message,"path",path.startsWith("/api/sheet/public/")?"/api/sheet/public/[REDACTED]":path));
  if(status==401 || status==403) result.put("code","ACCESS_DENIED");return result;}
 @ExceptionHandler(Exception.class)
 public ResponseEntity<?> handle(Exception ex,HttpServletRequest request) {
  int status=500;String message="Unexpected server error";
  if(ex instanceof ResponseStatusException e) {status=e.getStatusCode().value();message=e.getReason()==null?"Request failed":e.getReason();}
  else if(ex instanceof OptimisticLockingFailureException || ex instanceof OptimisticLockException || ex instanceof org.springframework.dao.PessimisticLockingFailureException || ex instanceof jakarta.persistence.PessimisticLockException || ex instanceof jakarta.persistence.LockTimeoutException) {status=409;message="Workbook changed; reopen before saving";}
  else if(ex instanceof MethodArgumentNotValidException || ex instanceof MethodArgumentTypeMismatchException || ex instanceof HttpMessageNotReadableException || ex instanceof IllegalArgumentException) {status=400;message="Invalid request payload or parameters";}
  var payload=new java.util.LinkedHashMap<String,Object>(body(status,message,request.getRequestURI()));
  if(ex instanceof ShareTokenException tokenError) {
   payload.put("code",tokenError.code());
   if(tokenError.configurationReason()!=null) payload.put("reason",tokenError.configurationReason());
  }
  else if(java.util.Set.of("TOKEN_NOT_RECOVERABLE","ENCRYPTION_KEY_UNAVAILABLE","TOKEN_ENCRYPTION_UNAVAILABLE").contains(message)) payload.put("code",message);
  if("TOKEN_NOT_RECOVERABLE".equals(payload.get("code"))) payload.put("message",
   "The original token was not stored for this legacy link. Its existing URL is unchanged, but it cannot be copied.");
  return ResponseEntity.status(status).body(payload);
 }
}
