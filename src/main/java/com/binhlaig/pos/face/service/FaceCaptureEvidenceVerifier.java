package com.binhlaig.pos.face.service;

import java.awt.image.BufferedImage;

/** Deployment-owned trusted capture boundary. Never implement from browser assertions alone.
 * Verify pinned issuer/signature, audience, attestation, canonical frame digest, ALL context
 * fields and bounded capture age/expiry. Atomically consume a globally unique capture ID in
 * durable shared storage before returning. Storage/provider failure must reject the capture.
 */
public interface FaceCaptureEvidenceVerifier {
    boolean available();
    void verifyAndConsume(BufferedImage frame, FaceLivenessService.CaptureContext context, String evidence);
}
