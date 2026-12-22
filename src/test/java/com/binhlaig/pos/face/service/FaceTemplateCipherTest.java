package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import org.junit.jupiter.api.Test;
import java.security.SecureRandom;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class FaceTemplateCipherTest {
    @Test void safeDiagnosticsDistinguishMissingMalformedAndUsableKeys() {
        var properties=new FaceProperties();var cipher=new FaceTemplateCipher(properties,"");
        assertThat(cipher.diagnostics()).isEqualTo(new FaceTemplateCipher.Diagnostics(false,false,false));
        properties.setTemplateActiveKeyVersion("v1");properties.setTemplateKeysJson("{\"v1\":\"invalid\"}");
        assertThat(cipher.diagnostics()).isEqualTo(new FaceTemplateCipher.Diagnostics(true,false,false));
        String secret=key();properties.setTemplateKeysJson("{\"v1\":\""+secret+"\"}");
        assertThat(cipher.diagnostics()).isEqualTo(new FaceTemplateCipher.Diagnostics(true,true,true));
        assertThat(cipher.diagnostics().toString()).doesNotContain(secret);
        properties.setTemplateActiveKeyVersion("missing");
        assertThat(cipher.diagnostics().activeKeyAvailable()).isFalse();
    }
    String key(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return Base64.getEncoder().encodeToString(bytes);}
    float[] vector(){float[] vector=new float[128];vector[0]=1;return vector;}
    @Test void authenticatedEncryptionRoundTripAndKeyRotation() {
        var properties=new FaceProperties();String first=key(),second=key();
        properties.setTemplateKeysJson("{\"v1\":\""+first+"\",\"v2\":\""+second+"\"}");properties.setTemplateActiveKeyVersion("v1");
        var cipher=new FaceTemplateCipher(properties,"");var encrypted=cipher.encrypt(1,2,"model",vector());
        assertThat(cipher.decrypt(1,2,"model","v1",encrypted.bytes())).containsExactly(vector());
        assertThat(cipher.encrypt(1,2,"model",vector()).bytes()).isNotEqualTo(encrypted.bytes());
        properties.setTemplateActiveKeyVersion("v2");
        float[] original=cipher.decrypt(1,2,"model",encrypted.keyVersion(),encrypted.bytes());
        var rotated=cipher.encrypt(1,2,"model",original);Arrays.fill(original,0);
        properties.setTemplateKeysJson("{\"v2\":\""+second+"\"}");
        assertThat(cipher.decrypt(1,2,"model",rotated.keyVersion(),rotated.bytes())).containsExactly(vector());
        assertThatThrownBy(()->cipher.decrypt(1,2,"model","v1",encrypted.bytes())).isInstanceOf(FaceException.class);
    }
    @Test void missingOrJwtReusedKeyFailsClosed() {
        var properties=new FaceProperties();var cipher=new FaceTemplateCipher(properties,"");assertThat(cipher.available()).isFalse();
        String jwt=key();properties.setTemplateKeysJson("{\"v1\":\""+jwt+"\"}");properties.setTemplateActiveKeyVersion("v1");
        assertThat(new FaceTemplateCipher(properties,jwt).available()).isFalse();
    }
    @Test void ciphertextAndTenantOrModelChangesAreRejected() {
        var properties=new FaceProperties();properties.setTemplateKeysJson("{\"v1\":\""+key()+"\"}");properties.setTemplateActiveKeyVersion("v1");
        var cipher=new FaceTemplateCipher(properties,"");var encrypted=cipher.encrypt(1,2,"model",vector());
        assertThatThrownBy(()->cipher.decrypt(2,2,"model","v1",encrypted.bytes())).isInstanceOf(FaceException.class);
        assertThatThrownBy(()->cipher.decrypt(1,3,"model","v1",encrypted.bytes())).isInstanceOf(FaceException.class);
        assertThatThrownBy(()->cipher.decrypt(1,2,"changed","v1",encrypted.bytes())).isInstanceOf(FaceException.class);
        encrypted.bytes()[20]^=1;
        assertThatThrownBy(()->cipher.decrypt(1,2,"model","v1",encrypted.bytes())).isInstanceOf(FaceException.class);
    }
}
