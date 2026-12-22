package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.model.FaceModelMetadata;
import com.binhlaig.pos.face.model.FaceModelType;

/** Deployment-owned approval boundary. Implement only after the documented independent evaluation.
 * Approval must bind the artifact digest, tensor schema, adapter version and reviewed evidence.
 * Neither model loading nor a successful synthetic probe is evidence of biometric accuracy.
 */
@FunctionalInterface
public interface FaceModelApproval {
    boolean approved(FaceModelType type, FaceModelMetadata metadata, String adapterVersion);
}
