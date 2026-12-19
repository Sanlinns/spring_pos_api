package com.binhlaig.pos.face;

import com.binhlaig.pos.common.GlobalExceptionHandler;
import com.binhlaig.pos.face.exception.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Face routes never log payloads/native/SQL causes, and every response forbids caching. */
@RestControllerAdvice(assignableTypes=FaceController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class FaceApiAdvice implements org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice<Object> {
    private final GlobalExceptionHandler errors=new GlobalExceptionHandler();
    @ExceptionHandler(FaceException.class)
    public ResponseEntity<?> face(FaceException ex,HttpServletRequest request){return errors.handleFace(ex,request);}
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<?> forbidden(Exception ex,HttpServletRequest request){return face(new FaceException(FaceErrorCode.FACE_FORBIDDEN),request);}
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> status(ResponseStatusException ex,HttpServletRequest request){return errors.handleResponseStatus(ex,request);}
    @ExceptionHandler({org.springframework.web.bind.MethodArgumentNotValidException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    public ResponseEntity<?> invalid(Exception ex,HttpServletRequest request){return face(new FaceException(FaceErrorCode.FACE_IMAGE_INVALID),request);}
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<?> size(Exception ex,HttpServletRequest request){return face(new FaceException(FaceErrorCode.FACE_IMAGE_TOO_LARGE),request);}
    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unavailable(Exception ex,HttpServletRequest request){return face(new FaceException(FaceErrorCode.FACE_SERVICE_UNAVAILABLE),request);}
    @Override public boolean supports(org.springframework.core.MethodParameter returnType,Class<? extends org.springframework.http.converter.HttpMessageConverter<?>> converter){return true;}
    @Override public Object beforeBodyWrite(Object body,org.springframework.core.MethodParameter returnType,MediaType type,
            Class<? extends org.springframework.http.converter.HttpMessageConverter<?>> converter,
            org.springframework.http.server.ServerHttpRequest request,org.springframework.http.server.ServerHttpResponse response) {
        response.getHeaders().setCacheControl("no-store, private");return body;
    }
}
