package com.binhlaig.pos.face.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Fixed messages only: never attach native exceptions, paths or biometric payloads. */
public class FaceException extends ResponseStatusException {
    private final FaceErrorCode code;

    public FaceException(FaceErrorCode code) {
        super(status(code), message(code));
        this.code = code;
    }

    public FaceErrorCode getCode() { return code; }

    private static HttpStatus status(FaceErrorCode code) {
        return switch (code) {
            case FACE_IMAGE_TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case FACE_SERVICE_BUSY, FACE_RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case FACE_CONSENT_REQUIRED -> HttpStatus.BAD_REQUEST;
            case FACE_FORBIDDEN -> HttpStatus.FORBIDDEN;
            case FACE_STAFF_UNAVAILABLE, FACE_NOT_REGISTERED -> HttpStatus.NOT_FOUND;
            case FACE_CHALLENGE_INVALID, FACE_MODEL_VERSION_MISMATCH -> HttpStatus.CONFLICT;
            case FACE_IMAGE_EMPTY, FACE_IMAGE_INVALID, FACE_IMAGE_UNSUPPORTED,
                 FACE_NOT_DETECTED, FACE_MULTIPLE_DETECTED, FACE_QUALITY_LOW -> HttpStatus.BAD_REQUEST;
            case FACE_LIVENESS_FAILED, FACE_VERIFICATION_FAILED -> HttpStatus.FORBIDDEN;
            default -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    private static String message(FaceErrorCode code) {
        return switch (code) {
            case FACE_AUTH_DISABLED -> "Face authentication is disabled.";
            case FACE_FORBIDDEN -> "Face operation is not authorized.";
            case FACE_STAFF_UNAVAILABLE -> "Active staff membership is required.";
            case FACE_CONSENT_REQUIRED -> "Explicit staff enrollment consent is required.";
            case FACE_CHALLENGE_INVALID -> "Challenge is invalid, expired or already used. Request a new challenge.";
            case FACE_NOT_REGISTERED -> "Staff face is not registered.";
            case FACE_MODEL_VERSION_MISMATCH -> "Face model has changed. Re-registration is required.";
            case FACE_RATE_LIMITED -> "Too many face requests. Try again later.";
            case FACE_IMAGE_EMPTY -> "An image is required.";
            case FACE_IMAGE_INVALID -> "Invalid image content.";
            case FACE_IMAGE_TOO_LARGE -> "Image exceeds the permitted limits.";
            case FACE_IMAGE_UNSUPPORTED -> "Only JPEG and PNG images are supported.";
            case FACE_SERVICE_BUSY -> "Face service is busy. Try again later.";
            case FACE_NOT_DETECTED -> "No face detected.";
            case FACE_MULTIPLE_DETECTED -> "Exactly one face is required.";
            case FACE_QUALITY_LOW -> "Face image quality is insufficient.";
            case FACE_LIVENESS_UNAVAILABLE -> "Face liveness verification is unavailable.";
            case FACE_LIVENESS_FAILED, FACE_VERIFICATION_FAILED -> "Face verification failed.";
            default -> "Face service is unavailable.";
        };
    }
}
