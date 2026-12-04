package com.binhlaig.pos.modules.sheet.exception;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
/** Fixed safe codes; never include credentials or provider/SQL exception messages. */
public final class ShareTokenException extends ResponseStatusException {
 public enum Code {
  TOKEN_NOT_RECOVERABLE(HttpStatus.CONFLICT), TOKEN_HASH_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
  SHARE_REVOKED(HttpStatus.GONE), ENCRYPTION_KEY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  TOKEN_DECRYPTION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR), SHARE_NOT_FOUND(HttpStatus.NOT_FOUND),
  ACCESS_DENIED(HttpStatus.FORBIDDEN);
  private final HttpStatus status;
  Code(HttpStatus status) {this.status=status;}
 }
 private final Code code;
 private final String configurationReason;
 public ShareTokenException(Code code) {this(code,null);}
 public ShareTokenException(Code code,String configurationReason) {super(code.status,code.name());this.code=code;this.configurationReason=configurationReason;}
 public String configurationReason() {return configurationReason;}
 public String code() {return code.name();}
}
