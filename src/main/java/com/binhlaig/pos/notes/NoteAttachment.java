package com.binhlaig.pos.notes;

import com.binhlaig.pos.auth.AccountPrincipal;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "note_attachments")
public class NoteAttachment {
    @Id UUID id;
    @Column(nullable = false, updatable = false) UUID noteId;
    @Column(nullable = false, updatable = false) Long shopId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false) AccountPrincipal.AccountType accountType;
    @Column(nullable = false, updatable = false) Long accountId;
    @Column(length = 255, updatable = false) String originalFilename;
    @Column(nullable = false, length = 500, updatable = false) String storageKey;
    @Column(nullable = false, length = 100, updatable = false) String contentType;
    @Column(nullable = false, updatable = false) long fileSize;
    @Column(updatable = false) Integer width;
    @Column(updatable = false) Integer height;
    @Column(nullable = false, updatable = false) Instant createdAt;
    protected NoteAttachment() {}

    NoteAttachment(UUID id, Note note, String filename, NoteImageStorage.Stored stored) {
        this.id = id; noteId = note.id; shopId = note.shopId;
        accountType = note.accountType; accountId = note.accountId;
        originalFilename = filename; storageKey = stored.key(); contentType = stored.contentType();
        fileSize = stored.size(); width = stored.width(); height = stored.height(); createdAt = Instant.now();
    }
}
