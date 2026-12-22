package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

/** JCA AES-256-GCM, random 96-bit nonce, 128-bit authentication tag. No custom cryptography. */
@Component
public class FaceTemplateCipher {
    private final FaceProperties properties;
    private final String jwtSecret;
    private final ObjectMapper mapper = new ObjectMapper();
    private final SecureRandom random = new SecureRandom();

    public FaceTemplateCipher(FaceProperties properties, @Value("${app.jwt.secret:}") String jwtSecret) {
        this.properties=properties; this.jwtSecret=jwtSecret;
    }

    public boolean available() {
        try { key(properties.getTemplateActiveKeyVersion()); return true; }
        catch (FaceException ex) { return false; }
    }

    public record Diagnostics(boolean encryptionConfigured, boolean activeKeyAvailable, boolean encryptionReady) {}

    public Diagnostics diagnostics() {
        boolean configured=properties.getTemplateKeysJson()!=null && !properties.getTemplateKeysJson().isBlank();
        boolean active=available();
        return new Diagnostics(configured,active,active);
    }

    private SecretKeySpec key(String version) {
        try {
            if(version==null || !version.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException();
            Map<String,String> keys=mapper.readValue(properties.getTemplateKeysJson(),new TypeReference<>() {});
            if(keys.size()>16 || !keys.containsKey(version)) throw new IllegalArgumentException();
            byte[] bytes=Base64.getDecoder().decode(keys.get(version));
            try {
                if(bytes.length!=32 || keys.get(version).equals(jwtSecret)) throw new IllegalArgumentException();
                if(jwtSecret!=null && !jwtSecret.isBlank()) {
                    byte[] jwt=Base64.getDecoder().decode(jwtSecret);
                    try { if(java.security.MessageDigest.isEqual(bytes,jwt)) throw new IllegalArgumentException(); }
                    finally { Arrays.fill(jwt,(byte)0); }
                }
                return new SecretKeySpec(bytes,"AES");
            } finally { Arrays.fill(bytes,(byte)0); }
        } catch(Exception ex) { throw new FaceException(FACE_ENCRYPTION_UNAVAILABLE); }
    }

    public record Sealed(byte[] bytes,String keyVersion) {
        @Override public String toString(){return "Sealed[redacted]";}
    }

    public Sealed encrypt(long shop,long staff,String model,float[] embedding) {
        if(embedding==null || embedding.length!=128) throw new FaceException(FACE_TEMPLATE_INVALID);
        String version=properties.getTemplateActiveKeyVersion();
        byte[] plain=new byte[embedding.length*4];
        try {
            var buffer=ByteBuffer.wrap(plain);
            for(float value:embedding) { if(!Float.isFinite(value)) throw new FaceException(FACE_TEMPLATE_INVALID); buffer.putFloat(value); }
            byte[] nonce=new byte[12]; random.nextBytes(nonce);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key(version),new GCMParameterSpec(128,nonce));
            cipher.updateAAD(aad(shop,staff,model,version));
            byte[] encrypted=cipher.doFinal(plain);
            return new Sealed(ByteBuffer.allocate(12+encrypted.length).put(nonce).put(encrypted).array(),version);
        } catch(FaceException ex) {throw ex;}
        catch(Exception ex) {throw new FaceException(FACE_ENCRYPTION_UNAVAILABLE);}
        finally {Arrays.fill(plain,(byte)0);}
    }

    public float[] decrypt(long shop,long staff,String model,String version,byte[] encrypted) {
        byte[] plain=null;
        try {
            if(encrypted==null || encrypted.length!=12+128*4+16) throw new FaceException(FACE_TEMPLATE_INVALID);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(version),new GCMParameterSpec(128,encrypted,0,12));
            cipher.updateAAD(aad(shop,staff,model,version));
            plain=cipher.doFinal(encrypted,12,encrypted.length-12);
            float[] result=new float[128]; var buffer=ByteBuffer.wrap(plain);
            for(int i=0;i<result.length;i++) {
                result[i]=buffer.getFloat();
                if(!Float.isFinite(result[i])) {Arrays.fill(result,0);throw new FaceException(FACE_TEMPLATE_INVALID);}
            }
            return result;
        } catch(FaceException ex) {throw ex;}
        catch(Exception ex) {throw new FaceException(FACE_TEMPLATE_INVALID);}
        finally {if(plain!=null) Arrays.fill(plain,(byte)0);}
    }

    private byte[] aad(long shop,long staff,String model,String version) {
        if(model==null || model.contains("\n") || version==null || version.contains("\n")) throw new FaceException(FACE_TEMPLATE_INVALID);
        return ("staff-face-template-v1\n"+shop+"\n"+staff+"\n"+model+"\n"+version).getBytes(StandardCharsets.UTF_8);
    }
}
