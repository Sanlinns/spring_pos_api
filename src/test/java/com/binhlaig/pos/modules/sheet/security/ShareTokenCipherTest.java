package com.binhlaig.pos.modules.sheet.security;
import com.binhlaig.pos.modules.sheet.service.WorkbookShareService;
import com.binhlaig.pos.modules.sheet.exception.ShareTokenException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
class ShareTokenCipherTest {
 String key=Base64.getEncoder().encodeToString(new byte[32]);
 void code(Runnable action,String code,int status) {
  assertThatThrownBy(action::run).isInstanceOfSatisfying(ShareTokenException.class,e->{assertThat(e.code()).isEqualTo(code);assertThat(e.getStatusCode().value()).isEqualTo(status);});
 }
 @Test void sameKeyAcrossRestartPreservesTokenAndFreshNoncesAreStored() {
  var cipher=new ShareTokenCipher(key);UUID share=UUID.randomUUID(),workbook=UUID.randomUUID();String token="a".repeat(43),hash=WorkbookShareService.hash(token);
  var first=cipher.encrypt(token,share,workbook,hash);var second=cipher.encrypt(token,share,workbook,hash);
  assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext()).doesNotContain(token);
  assertThat(first.nonce()).hasSize(16).isNotEqualTo(second.nonce());assertThat(first.keyVersion()).isEqualTo("v1");
  assertThat(new ShareTokenCipher(key).decrypt(first.ciphertext(),first.nonce(),first.keyVersion(),share,workbook,hash)).isEqualTo(token);
  code(()->cipher.decrypt(first.ciphertext(),first.nonce(),first.keyVersion(),UUID.randomUUID(),workbook,hash),"TOKEN_DECRYPTION_FAILED",500);
  code(()->cipher.decrypt(first.ciphertext(),first.nonce(),first.keyVersion(),share,UUID.randomUUID(),hash),"TOKEN_DECRYPTION_FAILED",500);
  code(()->cipher.decrypt(first.ciphertext(),first.nonce(),first.keyVersion(),share,workbook,WorkbookShareService.hash("b".repeat(43))),"TOKEN_DECRYPTION_FAILED",500);
  code(()->cipher.decrypt(first.ciphertext(),second.nonce(),first.keyVersion(),share,workbook,hash),"TOKEN_DECRYPTION_FAILED",500);
  code(()->cipher.decrypt("broken",first.nonce(),first.keyVersion(),share,workbook,hash),"TOKEN_DECRYPTION_FAILED",500);
  code(()->cipher.decrypt(first.ciphertext(),first.nonce(),"missing-version",share,workbook,hash),"ENCRYPTION_KEY_UNAVAILABLE",503);
  byte[] changed=new byte[32];Arrays.fill(changed,(byte)1);
  code(()->new ShareTokenCipher(Base64.getEncoder().encodeToString(changed)).decrypt(first.ciphertext(),first.nonce(),first.keyVersion(),share,workbook,hash),"TOKEN_DECRYPTION_FAILED",500);
 }
 @Test void distinguishesLegacyAbsentKeyAndWrongSizedKeyWithoutPlaintextFallback() {
  UUID share=UUID.randomUUID(),workbook=UUID.randomUUID();String token="a".repeat(43),hash=WorkbookShareService.hash(token);
  var encrypted=new ShareTokenCipher(key).encrypt(token,share,workbook,hash);
  code(()->new ShareTokenCipher(key).decrypt(null,null,null,share,workbook,hash),"TOKEN_NOT_RECOVERABLE",409);
  for(String encoded:List.of("","invalid!",Base64.getEncoder().encodeToString(new byte[16]))) {
   var cipher=new ShareTokenCipher(encoded);
   code(()->cipher.encrypt(token,share,workbook,hash),"ENCRYPTION_KEY_UNAVAILABLE",503);
   code(()->cipher.decrypt(encrypted.ciphertext(),encrypted.nonce(),encrypted.keyVersion(),share,workbook,hash),"ENCRYPTION_KEY_UNAVAILABLE",503);
   assertThat(cipher.recoverable(encrypted.ciphertext(),encrypted.nonce(),encrypted.keyVersion(),share,workbook,hash)).isFalse();
  }
 }

 @Test void springBindingUsesLegacyKeyWhenCanonicalAndOptionalVersionAreBlank() {
  new org.springframework.boot.test.context.runner.ApplicationContextRunner().withBean(ShareTokenCipher.class)
   .withPropertyValues("sheet.share-encryption-key-base64=", "sheet.share-token-key-base64="+key,"sheet.share-encryption-key-version=")
   .run(context->{
    assertThat(context).hasNotFailed();var cipher=context.getBean(ShareTokenCipher.class);
    assertThat(cipher.configurationStatus()).isEqualTo(ShareTokenCipher.ConfigurationStatus.READY);
    UUID share=UUID.randomUUID(),workbook=UUID.randomUUID();String token="a".repeat(43),hash=WorkbookShareService.hash(token);
    var encrypted=cipher.encrypt(token,share,workbook,hash);assertThat(encrypted.keyVersion()).isEqualTo("v1");
    assertThat(new ShareTokenCipher(key).decrypt(encrypted.ciphertext(),encrypted.nonce(),encrypted.keyVersion(),share,workbook,hash)).isEqualTo(token);
   });
 }
 @Test void configuredCanonicalKeyTakesPrecedenceAndInvalidCanonicalNeverSwitchesKeys() {
  byte[] other=new byte[32];Arrays.fill(other,(byte)1);String legacy=Base64.getEncoder().encodeToString(other);
  var cipher=new ShareTokenCipher(key,legacy,"v1");
  UUID share=UUID.randomUUID(),workbook=UUID.randomUUID();String token="a".repeat(43),hash=WorkbookShareService.hash(token);
  var encrypted=cipher.encrypt(token,share,workbook,hash);
  assertThat(new ShareTokenCipher(key).decrypt(encrypted.ciphertext(),encrypted.nonce(),encrypted.keyVersion(),share,workbook,hash)).isEqualTo(token);
  var invalid=new ShareTokenCipher("invalid!",legacy,"v1");
  assertThat(invalid.configurationStatus()).isEqualTo(ShareTokenCipher.ConfigurationStatus.KEY_INVALID_BASE64);
  code(()->invalid.encrypt(token,share,workbook,hash),"ENCRYPTION_KEY_UNAVAILABLE",503);
 }
 @Test void configurationFailureReasonsContainOnlySafeCategories() {
  Map<ShareTokenCipher.ConfigurationStatus,ShareTokenCipher> failures=Map.of(
   ShareTokenCipher.ConfigurationStatus.KEY_MISSING,new ShareTokenCipher(""),
   ShareTokenCipher.ConfigurationStatus.KEY_INVALID_BASE64,new ShareTokenCipher("invalid!"),
   ShareTokenCipher.ConfigurationStatus.KEY_WRONG_LENGTH,new ShareTokenCipher(Base64.getEncoder().encodeToString(new byte[16])),
   ShareTokenCipher.ConfigurationStatus.KEY_VERSION_INVALID,new ShareTokenCipher(key,"invalid version"));
  failures.forEach((expected,cipher)->{
   assertThat(cipher.configurationStatus()).isEqualTo(expected);
   assertThatThrownBy(()->cipher.encrypt("a".repeat(43),UUID.randomUUID(),UUID.randomUUID(),WorkbookShareService.hash("a".repeat(43))))
    .isInstanceOfSatisfying(ShareTokenException.class,e->{assertThat(e.getStatusCode().value()).isEqualTo(503);assertThat(e.configurationReason()).isEqualTo(expected.name());});
  });
 }
}
