package com.binhlaig.pos.market.exception;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.util.Map;

@RestControllerAdvice(basePackages="com.binhlaig.pos.market")
@org.springframework.core.annotation.Order(0)
public class MarketExceptionHandler {
    private ResponseEntity<?> error(int status,String code,String message) {
        return ResponseEntity.status(status).body(Map.of("status",status,"code",code,"message",message));
    }
    @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<?> status(ResponseStatusException e) {
        int s=e.getStatusCode().value();
        String code=switch(s) { case 400->"INVALID_REQUEST"; case 401->"UNAUTHORIZED"; case 403->"FORBIDDEN";
            case 404->"NOT_FOUND"; case 409->"CONFLICT"; case 503->"MARKET_UNAVAILABLE"; default->"REQUEST_FAILED"; };
        return error(s,code,e.getReason()==null?"Request failed":e.getReason());
    }
    @ExceptionHandler(DataIntegrityViolationException.class) public ResponseEntity<?> conflict() {
        return error(409,"CONFLICT","Store slug or association conflicts with existing data");
    }
    @ExceptionHandler(com.binhlaig.pos.shopfeature.FeatureDisabledException.class) public ResponseEntity<?> feature() {
        return error(403,"FEATURE_DISABLED","Products are disabled for this shop");
    }
    @ExceptionHandler({MethodArgumentNotValidException.class,MethodArgumentTypeMismatchException.class,HttpMessageNotReadableException.class})
    public ResponseEntity<?> invalid() { return error(400,"INVALID_REQUEST","Invalid request fields"); }
}
