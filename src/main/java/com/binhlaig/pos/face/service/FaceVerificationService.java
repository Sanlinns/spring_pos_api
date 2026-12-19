package com.binhlaig.pos.face.service;

import java.awt.image.BufferedImage;
import org.springframework.security.core.Authentication;

public interface FaceVerificationService {
    /**
     * Phase 2 must derive the shop from authenticatedContext (never from a request shop ID),
     * retrieve only claimedStaffId within that shop and validate a server-issued challenge.
     * Return only after required PAD and calibrated one-to-one comparison succeed.
     * No template is accepted from the browser. No identity search or token issuance here.
     */
    void verifyClaimedStaff(Authentication authenticatedContext, long claimedStaffId,
                            BufferedImage presentedImage, String serverChallengeId);
}
