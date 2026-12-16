package com.binhlaig.pos.notes.share;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="note_share_submissions",uniqueConstraints=@UniqueConstraint(columnNames={"share_link_id","request_id"}))
public class NoteSubmission {
    @Id UUID id;
    @Column(nullable=false,updatable=false) UUID shareLinkId;
    @Column(nullable=false,updatable=false) UUID requestId;
    @Column(nullable=false,length=64,updatable=false) String payloadHash;
    @Column(nullable=false,updatable=false) Instant submittedAt;
    protected NoteSubmission() {}
    NoteSubmission(UUID share,UUID request,String hash,Instant submittedAt) {
        id=UUID.randomUUID();shareLinkId=share;requestId=request;payloadHash=hash;this.submittedAt=submittedAt;
    }
}
