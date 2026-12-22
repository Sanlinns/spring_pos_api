package com.binhlaig.pos.face.service;

import java.awt.image.BufferedImage;

public interface FaceLivenessService {
    /** Must become true only for an independently approved, validated PAD evidence protocol. */
    default boolean available() { return false; }
    /** Must throw if unavailable or rejected. Blink/head movement alone is insufficient. */
    void requireLivePresentation(BufferedImage image, String serverChallengeId);

    record CaptureContext(long shopId,long staffId,java.util.UUID sessionId,String purpose,String challenge) {
        @Override public String toString(){return "CaptureContext[redacted]";}
    }

    /** A supported provider must validate trusted evidence against ALL context fields and the
     * submitted frame, expiry, signature/attestation and a durable single-use capture ID.
     * Legacy single-image implementations cannot satisfy this protocol automatically.
     * Never trust a client-supplied score or live=true flag. See face-validation-checklist.md.
     */
    default void requireLivePresentation(BufferedImage image,CaptureContext context,String protectedEvidence) {
        throw new com.binhlaig.pos.face.exception.FaceException(
                com.binhlaig.pos.face.exception.FaceErrorCode.FACE_LIVENESS_UNAVAILABLE);
    }
}
