package com.binhlaig.pos.face.service;

import java.awt.image.BufferedImage;

public interface FaceLivenessService {
    /** Must become true only for an independently approved, validated PAD evidence protocol. */
    default boolean available() { return false; }
    /** Must throw if unavailable or rejected. Blink/head movement alone is insufficient. */
    void requireLivePresentation(BufferedImage image, String serverChallengeId);
}
