package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.exception.FaceException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.FACE_CHALLENGE_INVALID;

final class FaceTokens {
    private static final SecureRandom RANDOM=new SecureRandom();
    private FaceTokens() {}
    static String create() {byte[] bytes=new byte[32];RANDOM.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    static String hash(String token) {
        if(token==null || !token.matches("[A-Za-z0-9_-]{43}")) throw new FaceException(FACE_CHALLENGE_INVALID);
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));}
        catch(NoSuchAlgorithmException ex){throw new IllegalStateException("Required JCA digest unavailable");}
    }
}
