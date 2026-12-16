package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.notes.NoteException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice(assignableTypes={NoteShareController.class,PublicNoteController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class NoteShareExceptionHandler {
    @ExceptionHandler(NoteShareException.class) ResponseEntity<?> share(NoteShareException ex) {return error(ex.status.value(),ex.code,ex.getMessage());}
    @ExceptionHandler(NoteException.class) ResponseEntity<?> note(NoteException ex) {
        if(ex.getStatusCode().value()>=500) return unexpected(ex);
        return error(ex.getStatusCode().value(),ex.getCode(),ex.getReason());
    }
    @ExceptionHandler(MaxUploadSizeExceededException.class) ResponseEntity<?> large(Exception ex) {return error(413,"IMAGE_TOO_LARGE","Image or request exceeds the size limit.");}
    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.multipart.MultipartException.class,org.springframework.web.HttpMediaTypeNotSupportedException.class})
    ResponseEntity<?> malformed(Exception ex) {return error(400,"INVALID_NOTE_CONTENT","Invalid request body or form fields.");}
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class) ResponseEntity<?> denied(Exception ex) {return error(403,"FORBIDDEN","This action is not permitted.");}
    @ExceptionHandler(ResponseStatusException.class) ResponseEntity<?> status(ResponseStatusException ex) {
        int code=ex.getStatusCode().value();
        if(code==401) return error(401,"UNAUTHORIZED","Authentication required.");
        if(code==403) return error(403,"FORBIDDEN","This action is not permitted.");
        return unexpected(ex);
    }
    @ExceptionHandler(Exception.class) ResponseEntity<?> unexpected(Exception ex) {return error(500,"PUBLIC_NOTE_SUBMISSION_FAILED","Unable to process note submission.");}
    private ResponseEntity<?> error(int status,String code,String message) {
        return ResponseEntity.status(status).header("Cache-Control","private, no-store").body(NoteShareErrors.body(status,code,message));
    }
}
