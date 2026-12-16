package com.binhlaig.pos.notes;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.notes.dto.CreateNoteRequest;
import com.binhlaig.pos.notes.dto.NoteResponse;
import com.binhlaig.pos.notes.dto.UpdateNoteRequest;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class NoteService {
    private final NoteRepository notes;
    private final NoteImageService images;

    public NoteService(NoteRepository notes, NoteImageService images) {
        this.notes = notes;
        this.images = images;
    }

    @Transactional(readOnly = true)
    public List<NoteResponse> list(Authentication authentication) {
        var owner = AccountPrincipal.require(authentication);
        return notes.findAllByShopIdAndAccountTypeAndAccountIdOrderByUpdatedAtDescIdDesc(
                        owner.shopId(), owner.accountType(), owner.accountId())
                .stream().map(this::response).toList();
    }

    @Transactional(readOnly = true)
    public NoteResponse get(Authentication authentication, UUID id) {
        return response(owned(authentication, id));
    }

    public NoteResponse create(Authentication authentication, CreateNoteRequest request) {
        var owner = AccountPrincipal.require(authentication);
        JsonNode body = object(request == null ? null : request.fields(), Set.of("title", "content"));
        var note = new Note(owner, title(body.get("title")),
                body.has("content") ? content(body.get("content")) : "");
        return response(notes.saveAndFlush(note));
    }

    public NoteResponse update(Authentication authentication, UUID id, UpdateNoteRequest request) {
        Note note = ownedForWrite(authentication, id);
        JsonNode body = object(request == null ? null : request.fields(), Set.of("title", "content", "revision"));
        long revision = revision(body.get("revision"));
        if (!body.has("title") && !body.has("content")) {
            throw NoteException.invalid("NOTE_INVALID_REQUEST", "Submit title or content.");
        }
        String title = body.has("title") ? title(body.get("title")) : note.title;
        String content = body.has("content") ? content(body.get("content")) : note.content;
        if (note.revision != revision) {
            throw NoteException.conflict();
        }
        images.validateReferences(note, content);
        note.title = title;
        note.content = content;
        // Identical autosaves must also advance revision and the visible millisecond timestamp.
        Instant now = Instant.now();
        Instant next = note.updatedAt.plusMillis(1);
        note.updatedAt = now.isAfter(next) ? now : next;
        notes.flush(); // @Version checks and increments in the same SQL update.
        return response(note);
    }

    public void delete(Authentication authentication, UUID id, long revision) {
        if (revision < 0) {
            throw NoteException.invalid("NOTE_INVALID_REVISION", "Revision must be a non-negative integer.");
        }
        Note note = ownedForWrite(authentication, id);
        if (note.revision != revision) {
            throw NoteException.conflict();
        }
        images.removeForNote(note);
        notes.delete(note);
        notes.flush(); // Entity delete includes the version predicate.
    }

    /** Internal creation boundary: ownership comes exclusively from a validated share-link record. */
    public NoteResponse createPublicSubmission(Long shopId, com.binhlaig.pos.auth.AccountPrincipal.AccountType type,
            Long accountId, UUID shareId, String title, String content, String submittedBy, java.time.Instant submittedAt,
            java.util.List<org.springframework.web.multipart.MultipartFile> files) {
        Note note = new Note(shopId, type, accountId, title(com.fasterxml.jackson.databind.node.TextNode.valueOf(title)),
                content(com.fasterxml.jackson.databind.node.TextNode.valueOf(content)));
        note.source = "PUBLIC_SHARE"; note.shareLinkId = shareId;
        note.submittedBy = submittedBy; note.submittedAt = submittedAt;
        // Prepare bytes before the initial INSERT so a brand-new submitted note still starts at revision 0.
        var prepared = images.prepareNewNote(note, files);
        StringBuilder markdown = new StringBuilder(content);
        for (NoteAttachment image : prepared) {
            markdown.append("\n\n![Image](/api/notes/").append(note.id).append("/images/").append(image.id).append(")");
        }
        note.content = content(com.fasterxml.jackson.databind.node.TextNode.valueOf(markdown.toString()));
        Note saved = notes.saveAndFlush(note);
        images.persistPrepared(prepared);
        return response(saved);
    }

    private Note ownedForWrite(Authentication authentication, UUID id) {
        var owner = AccountPrincipal.require(authentication);
        return notes.lockOwned(id, owner.shopId(), owner.accountType(), owner.accountId())
                .orElseThrow(() -> new NoteException(HttpStatus.NOT_FOUND, "NOTE_NOT_FOUND", "Note not found."));
    }

    private Note owned(Authentication authentication, UUID id) {
        var owner = AccountPrincipal.require(authentication);
        return notes.findByIdAndShopIdAndAccountTypeAndAccountId(
                        id, owner.shopId(), owner.accountType(), owner.accountId())
                .orElseThrow(() -> new NoteException(HttpStatus.NOT_FOUND, "NOTE_NOT_FOUND", "Note not found."));
    }

    private JsonNode object(JsonNode body, Set<String> allowed) {
        if (body == null || !body.isObject()) {
            throw NoteException.invalid("NOTE_INVALID_REQUEST", "A JSON object is required.");
        }
        body.fieldNames().forEachRemaining(field -> {
            if (!allowed.contains(field)) {
                throw NoteException.invalid("NOTE_INVALID_REQUEST", "Unsupported request field.");
            }
        });
        return body;
    }

    private String title(JsonNode value) {
        String message = "A nonblank title of at most 160 characters is required.";
        if (value == null || !value.isTextual()) {
            throw NoteException.invalid("NOTE_INVALID_TITLE", message);
        }
        String title = value.textValue().strip();
        if (title.isBlank() || title.codePointCount(0, title.length()) > 160 || title.indexOf(0) >= 0) {
            throw NoteException.invalid("NOTE_INVALID_TITLE", message);
        }
        return title;
    }

    private String content(JsonNode value) {
        if (value == null || !value.isTextual() || value.textValue().indexOf(0) >= 0) {
            throw NoteException.invalid("NOTE_INVALID_CONTENT", "Content must be text without null characters.");
        }
        String content = value.textValue();
        if (content.codePointCount(0, content.length()) > 100000) {
            throw NoteException.invalid("NOTE_CONTENT_TOO_LONG", "Content exceeds 100000 characters.");
        }
        return content;
    }

    private long revision(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw NoteException.invalid("NOTE_INVALID_REVISION", "Revision must be a non-negative integer.");
        }
        return value.longValue();
    }

    private NoteResponse response(Note note) {
        return new NoteResponse(note.id, note.title, note.content, note.createdAt.toEpochMilli(),
                note.updatedAt.toEpochMilli(), note.revision,
                note.source == null ? "PRIVATE" : note.source, note.submittedBy,
                note.submittedAt == null ? null : note.submittedAt.toEpochMilli(), note.shareLinkId);
    }
}
