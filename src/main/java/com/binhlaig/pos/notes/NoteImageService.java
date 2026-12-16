package com.binhlaig.pos.notes;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.notes.dto.NoteImageResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.time.Instant;
import java.util.*;

@Service
@Transactional(timeout = 60)
public class NoteImageService {
    private final NoteRepository notes;
    private final NoteAttachmentRepository attachments;
    private final NoteImageStorage storage;
    private final NoteImageCleanup cleanup;
    private final int maxImages;
    public record Download(NoteImageResponse metadata, InputStreamResource resource) {}

    public NoteImageService(NoteRepository notes, NoteAttachmentRepository attachments, NoteImageStorage storage,
            NoteImageCleanup cleanup, @Value("${app.notes.max-images-per-note:30}") int maxImages) {
        if (maxImages < 1 || maxImages > 30) throw new IllegalArgumentException("Invalid notes attachment limit");
        this.notes = notes; this.attachments = attachments; this.storage = storage; this.cleanup = cleanup; this.maxImages = maxImages;
    }

    public NoteImageResponse upload(Authentication authentication, UUID noteId, MultipartFile file) {
        Note note = owned(authentication, noteId, true);
        if (attachments.countByNoteIdAndShopIdAndAccountTypeAndAccountId(noteId, note.shopId, note.accountType, note.accountId) >= maxImages)
            throw new NoteImageException(HttpStatus.CONFLICT, "IMAGE_LIMIT_EXCEEDED", "This note has reached its image limit.");
        UUID imageId = UUID.randomUUID();
        String filename = storage.filename(file);
        NoteImageStorage.Stored stored = storage.write(note, imageId, file);
        cleanup.rollbackUpload(stored.key());
        return response(attachments.saveAndFlush(new NoteAttachment(imageId, note, filename, stored)));
    }

    /** Only NoteService uses this for an unpublished new note within its creation transaction. */
    List<NoteAttachment> prepareNewNote(Note note, List<MultipartFile> files) {
        if (files.size() > maxImages)
            throw new NoteImageException(HttpStatus.CONFLICT, "IMAGE_LIMIT_EXCEEDED", "This note has reached its image limit.");
        List<NoteAttachment> prepared = new ArrayList<>();
        for (MultipartFile file : files) {
            UUID imageId = UUID.randomUUID();
            String filename = storage.filename(file);
            var stored = storage.write(note, imageId, file);
            cleanup.rollbackUpload(stored.key());
            prepared.add(new NoteAttachment(imageId, note, filename, stored));
        }
        return prepared;
    }

    void persistPrepared(List<NoteAttachment> prepared) {
        attachments.saveAll(prepared); attachments.flush();
    }

    @Transactional(readOnly = true)
    public List<NoteImageResponse> list(Authentication authentication, UUID noteId) {
        return all(owned(authentication, noteId, false)).stream().map(this::response).toList();
    }

    @Transactional(readOnly = true)
    public Download download(Authentication authentication, UUID noteId, UUID imageId) {
        Note parent = owned(authentication, noteId, false);
        NoteAttachment image = image(parent, imageId);
        // Both ownership checks finish before any filesystem content is opened.
        return new Download(response(image), new InputStreamResource(storage.open(image.storageKey)));
    }

    public void delete(Authentication authentication, UUID noteId, UUID imageId) {
        Note note = owned(authentication, noteId, true);
        NoteAttachment image = image(note, imageId);
        if (NoteImageReferences.contains(note.content, image.id))
            throw new NoteImageException(HttpStatus.CONFLICT, "IMAGE_STILL_REFERENCED", "Remove the image reference from the note before deleting it.");
        remove(image);
    }

    /** Called inside the note deletion transaction, while its owner-scoped row lock is held. */
    void removeForNote(Note note) {
        cleanup.queue(all(note).stream().map(image -> image.storageKey).toList());
        // ON DELETE CASCADE removes attachment metadata atomically with the parent.
    }

    /** Called before autosave while holding the same parent lock as image deletion/cleanup. */
    void validateReferences(Note note, String content) {
        Set<UUID> ids = NoteImageReferences.localIds(note.id, content);
        if (ids.isEmpty()) return;
        Set<UUID> present = new HashSet<>();
        for (NoteAttachment image : all(note)) present.add(image.id);
        if (!present.containsAll(ids)) throw NoteImageException.missing();
    }

    public void pruneUnreferenced(NoteAttachment candidate, Instant cutoff) {
        var locked = notes.lockOwned(candidate.noteId, candidate.shopId, candidate.accountType, candidate.accountId);
        if (locked.isEmpty()) return;
        Note note = locked.get();
        var current = attachments.findByIdAndNoteIdAndShopIdAndAccountTypeAndAccountId(
                candidate.id, note.id, note.shopId, note.accountType, note.accountId);
        if (current.isPresent() && current.get().createdAt.isBefore(cutoff)
                && !NoteImageReferences.contains(note.content, candidate.id)) remove(current.get());
    }

    private void remove(NoteAttachment image) {
        cleanup.queue(List.of(image.storageKey));
        attachments.delete(image); attachments.flush();
    }

    private Note owned(Authentication authentication, UUID id, boolean lock) {
        var owner = AccountPrincipal.require(authentication);
        var found = lock ? notes.lockOwned(id, owner.shopId(), owner.accountType(), owner.accountId())
                : notes.findByIdAndShopIdAndAccountTypeAndAccountId(id, owner.shopId(), owner.accountType(), owner.accountId());
        return found.orElseThrow(() -> new NoteException(HttpStatus.NOT_FOUND, "NOTE_NOT_FOUND", "Note not found."));
    }

    private List<NoteAttachment> all(Note note) {
        return attachments.findAllByNoteIdAndShopIdAndAccountTypeAndAccountIdOrderByCreatedAtAscIdAsc(
                note.id, note.shopId, note.accountType, note.accountId);
    }

    private NoteAttachment image(Note note, UUID id) {
        return attachments.findByIdAndNoteIdAndShopIdAndAccountTypeAndAccountId(
                id, note.id, note.shopId, note.accountType, note.accountId).orElseThrow(NoteImageException::missing);
    }

    private NoteImageResponse response(NoteAttachment image) {
        return new NoteImageResponse(image.id, image.noteId, image.originalFilename, image.contentType, image.fileSize,
                image.width, image.height, "/api/notes/" + image.noteId + "/images/" + image.id, image.createdAt.toEpochMilli());
    }
}
