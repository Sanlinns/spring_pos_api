package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.notes.*;
import com.binhlaig.pos.notes.share.dto.PublicNoteSubmissionResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.time.Instant;
import java.util.*;

@Service
public class PublicNoteService {
    private final NoteShareLinkRepository links;
    private final NoteSubmissionRepository submissions;
    private final NoteShareService shares;
    private final NoteService notes;
    public PublicNoteService(NoteShareLinkRepository links,NoteSubmissionRepository submissions,NoteShareService shares,NoteService notes) {
        this.links=links;this.submissions=submissions;this.shares=shares;this.notes=notes;
    }
    @Transactional(timeout=120)
    public PublicNoteSubmissionResponse submit(String token,String requestId,String title,String content,String submittedBy,List<MultipartFile> files) {
        NoteShareLink link=links.lockToken(NoteShareTokens.tokenHash(token)).orElseThrow(NoteShareException::invalid);
        shares.usable(link);
        var payload=new PublicNotePayload(requestId,title,content,submittedBy,files);
        if(!payload.images.isEmpty() && !link.allowImages) throw new NoteShareException(HttpStatus.FORBIDDEN,"IMAGE_UPLOAD_DISABLED","Image uploads are disabled for this link.");
        if(payload.images.size()>link.maxImages) throw NoteShareException.bad("IMAGE_LIMIT_EXCEEDED","Too many images for this link.");
        String hash=payload.fingerprint();
        var previous=submissions.findByShareLinkIdAndRequestId(link.id,payload.requestId);
        if(previous.isPresent()) {
            if(!previous.get().payloadHash.equals(hash)) throw new NoteShareException(HttpStatus.CONFLICT,"IDEMPOTENCY_CONFLICT","requestId was already used with different submission data.");
            return PublicNoteSubmissionResponse.success(previous.get().submittedAt.toEpochMilli());
        }
        if(link.submissionCount>=link.maxSubmissions) throw NoteShareException.limit();
        Instant submittedAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        try {
            notes.createPublicSubmission(link.shopId,link.accountType,link.accountId,link.id,payload.title,payload.content,
                    payload.submittedBy,submittedAt,payload.images);
        } catch(NoteException ex) {
            String code=ex.getCode();
            if(code.equals("NOTE_INVALID_TITLE")) throw NoteShareException.bad("INVALID_NOTE_TITLE","Invalid note title.");
            if(code.equals("NOTE_CONTENT_TOO_LONG") || code.equals("NOTE_INVALID_CONTENT")) throw NoteShareException.bad("INVALID_NOTE_CONTENT","Note content exceeds the permitted limit.");
            if(code.equals("IMAGE_LIMIT_EXCEEDED")) throw NoteShareException.bad(code,"Too many images for this note.");
            if(ex instanceof NoteImageException && ex.getStatusCode().value()==400) throw NoteShareException.bad("INVALID_IMAGE","An uploaded image is invalid or unsupported.");
            throw ex;
        }
        shares.usable(link); // Recheck expiry and account/shop status after image validation.
        link.submissionCount++;link.updatedAt=Instant.now();
        submissions.saveAndFlush(new NoteSubmission(link.id,payload.requestId,hash,submittedAt));
        return PublicNoteSubmissionResponse.success(submittedAt.toEpochMilli());
    }
}
