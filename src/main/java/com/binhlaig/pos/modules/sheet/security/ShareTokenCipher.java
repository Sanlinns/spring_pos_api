package com.binhlaig.pos.modules.sheet.security;

import com.binhlaig.pos.modules.sheet.service.WorkbookShareService;
import com.binhlaig.pos.modules.sheet.exception.ShareTokenException;
import static com.binhlaig.pos.modules.sheet.exception.ShareTokenException.Code.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.spec.GCMParameterSpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Component
public final class ShareTokenCipher {
 private static final SecureRandom RANDOM=new SecureRandom();
 private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(ShareTokenCipher.class);
 public enum ConfigurationStatus { READY, KEY_MISSING, KEY_INVALID_BASE64, KEY_WRONG_LENGTH, KEY_VERSION_INVALID }
 private final SecretKey key;
 private final String keyVersion;
 private final ConfigurationStatus configurationStatus;
 @Autowired
 public ShareTokenCipher(@Value("${sheet.share-encryption-key-base64:}") String canonicalKey,
                         @Value("${sheet.share-token-key-base64:}") String legacyKey,
                         @Value("${sheet.share-encryption-key-version:v1}") String configuredVersion) {
  // A blank canonical environment variable must not mask an existing legacy key.
  // A nonblank but invalid canonical key fails closed: never silently select another key.
  String encodedKey=canonicalKey==null || canonicalKey.isBlank()?legacyKey:canonicalKey;
  String version=configuredVersion==null || configuredVersion.isBlank()?"v1":configuredVersion.strip();
  SecretKey parsed=null;ConfigurationStatus status=ConfigurationStatus.KEY_MISSING;
  if(encodedKey!=null && !encodedKey.isBlank()) {
   try {
    byte[] bytes=Base64.getDecoder().decode(encodedKey.strip());
    if(bytes.length!=32) status=ConfigurationStatus.KEY_WRONG_LENGTH;
    else if(!version.matches("[A-Za-z0-9_-]{1,32}")) status=ConfigurationStatus.KEY_VERSION_INVALID;
    else {parsed=new SecretKeySpec(bytes,"AES");status=ConfigurationStatus.READY;}
    Arrays.fill(bytes,(byte)0);
   } catch(IllegalArgumentException ignored) {status=ConfigurationStatus.KEY_INVALID_BASE64;}
  }
  key=parsed;keyVersion=version;configurationStatus=status;
  if(status!=ConfigurationStatus.READY) LOG.warn("sheet_share_encryption status={} configure persistent SHEET_SHARE_ENCRYPTION_KEY_BASE64 (Base64 of exactly 32 bytes) and SHEET_SHARE_ENCRYPTION_KEY_VERSION",status);
 }
 public ShareTokenCipher(String encodedKey,String version) {this(encodedKey,"",version);}
 public ShareTokenCipher(String encodedKey) {this(encodedKey,"","v1");}
 public ConfigurationStatus configurationStatus() {return configurationStatus;}
 public record Encrypted(String ciphertext,String nonce,String keyVersion) {
  @Override public String toString() {return "Encrypted[REDACTED]";}
 }
 private byte[] context(UUID share,UUID workbook,String hash) {
  // Retain V63 authenticated-data contract so existing v1 envelopes remain readable.
  return ("sheet-share-v1:"+share+":"+workbook+":"+hash).getBytes(StandardCharsets.US_ASCII);
 }
 private void requireKey(String version) {
  if(key==null) throw new ShareTokenException(ENCRYPTION_KEY_UNAVAILABLE,configurationStatus.name());
  if(!Objects.equals(keyVersion,version)) throw new ShareTokenException(ENCRYPTION_KEY_UNAVAILABLE,"KEY_VERSION_UNAVAILABLE");
 }
 public Encrypted encrypt(String token,UUID share,UUID workbook,String hash) {
  requireKey(keyVersion);
  if(!WorkbookShareService.matches(token,hash)) throw new ShareTokenException(TOKEN_HASH_MISMATCH);
  try {
   byte[] iv=new byte[12];RANDOM.nextBytes(iv);
   Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
   cipher.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,iv));cipher.updateAAD(context(share,workbook,hash));
   byte[] encrypted=cipher.doFinal(token.getBytes(StandardCharsets.US_ASCII));
   byte[] result=Arrays.copyOf(iv,iv.length+encrypted.length);
   System.arraycopy(encrypted,0,result,iv.length,encrypted.length);
   return new Encrypted("v1."+Base64.getUrlEncoder().withoutPadding().encodeToString(result),
    Base64.getUrlEncoder().withoutPadding().encodeToString(iv),keyVersion);
  } catch(GeneralSecurityException ex) {throw new ShareTokenException(ENCRYPTION_KEY_UNAVAILABLE,"CRYPTOGRAPHY_UNAVAILABLE");}
 }
 public String decrypt(String encrypted,String nonce,String version,UUID share,UUID workbook,String hash) {
  if(encrypted==null) throw new ShareTokenException(TOKEN_NOT_RECOVERABLE);
  requireKey(version);
  try {
   if(!encrypted.startsWith("v1.") || encrypted.length()>256 || nonce==null) throw new IllegalArgumentException();
   byte[] bytes=Base64.getUrlDecoder().decode(encrypted.substring(3));
   if(bytes.length!=71 || !Arrays.equals(Arrays.copyOf(bytes,12),Base64.getUrlDecoder().decode(nonce))) throw new IllegalArgumentException();
   Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
   cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,Arrays.copyOf(bytes,12)));
   cipher.updateAAD(context(share,workbook,hash));
   byte[] plaintext=cipher.doFinal(Arrays.copyOfRange(bytes,12,bytes.length));
   String token=new String(plaintext,StandardCharsets.US_ASCII);Arrays.fill(plaintext,(byte)0);
   if(!WorkbookShareService.matches(token,hash)) throw new ShareTokenException(TOKEN_HASH_MISMATCH);
   return token;
  } catch(GeneralSecurityException | IllegalArgumentException ex) {throw new ShareTokenException(TOKEN_DECRYPTION_FAILED);}
 }
 public boolean recoverable(String encrypted,String nonce,String version,UUID share,UUID workbook,String hash) {
  try {decrypt(encrypted,nonce,version,share,workbook,hash);return true;}
  catch(ShareTokenException ex) {return false;}
 }
 @Override public String toString() {return "ShareTokenCipher[key=REDACTED]";}
}
