package com.binhlaig.pos.notes.share;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

final class NoteShareTokens {
    private static final SecureRandom RANDOM=new SecureRandom();
    private NoteShareTokens() {}
    static String generate() {byte[] bytes=new byte[32];RANDOM.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    static String tokenHash(String token) {
        if(token==null || !token.matches("[A-Za-z0-9_-]{43}")) throw NoteShareException.invalid();
        return hash(token);
    }
    static MessageDigest digest() {
        try {return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException ex) {throw new IllegalStateException("Required digest is unavailable");}
    }
    static String hash(String text) {return HexFormat.of().formatHex(digest().digest(text.getBytes(StandardCharsets.UTF_8)));}
}
