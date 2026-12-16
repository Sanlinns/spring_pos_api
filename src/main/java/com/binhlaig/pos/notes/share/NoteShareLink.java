package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.auth.AccountPrincipal.AccountType;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="note_share_links")
public class NoteShareLink {
    @Id UUID id;
    @Column(nullable=false,updatable=false) Long shopId;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=20,updatable=false) AccountType accountType;
    @Column(nullable=false,updatable=false) Long accountId;
    @Column(nullable=false,length=160) String linkName;
    @Column(nullable=false,length=64,unique=true) String tokenHash;
    @Column(nullable=false) boolean active;
    @Column(nullable=false) boolean allowImages;
    @Column(nullable=false) int maxImages;
    @Column(nullable=false) int maxSubmissions;
    @Column(nullable=false) int submissionCount;
    @Column(nullable=false) Instant expiresAt;
    @Column(nullable=false,updatable=false) Instant createdAt;
    @Column(nullable=false) Instant updatedAt;
    Instant revokedAt;
    protected NoteShareLink() {}
    String status(Instant now) {
        if (!active || revokedAt!=null) return "REVOKED";
        if (!expiresAt.isAfter(now)) return "EXPIRED";
        if (submissionCount>=maxSubmissions) return "LIMIT_REACHED";
        return "ACTIVE";
    }
}
