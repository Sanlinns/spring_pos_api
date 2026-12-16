package com.binhlaig.pos.notes;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import java.time.Instant;

@Component
@EnableScheduling
public class NoteImageJanitor {
    private static final Logger LOG = LoggerFactory.getLogger(NoteImageJanitor.class);
    private final NoteAttachmentRepository attachments;
    private final NoteImageService images;
    private final NoteImageCleanup cleanup;
    private final NoteImageStorage storage;
    private final long graceSeconds;
    private final boolean enabled;
    public NoteImageJanitor(NoteAttachmentRepository attachments, NoteImageService images, NoteImageCleanup cleanup,
            NoteImageStorage storage, @Value("${app.notes.orphan-grace-seconds:86400}") long graceSeconds,
            @Value("${app.notes.cleanup-enabled:true}") boolean enabled) {
        if (graceSeconds < 3600) throw new IllegalArgumentException("Notes orphan grace period must be at least one hour");
        this.attachments = attachments; this.images = images; this.cleanup = cleanup;
        this.storage = storage; this.graceSeconds = graceSeconds; this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${app.notes.cleanup-interval-ms:3600000}", initialDelayString = "${app.notes.cleanup-interval-ms:3600000}")
    public void scheduled() { if (enabled) runCleanup(); }

    public void runCleanup() {
        cleanup.drain();
        Instant cutoff = Instant.now().minusSeconds(graceSeconds);
        try {
            for (int page = 0; ; page++) {
                var batch = attachments.findByCreatedAtBeforeOrderByCreatedAtAscIdAsc(cutoff, PageRequest.of(page, 100));
                for (NoteAttachment candidate : batch) images.pruneUnreferenced(candidate, cutoff);
                if (batch.size() < 100) break;
            }
            storage.removeUntracked(cutoff, attachments::existsByStorageKey);
        } catch (RuntimeException ex) { LOG.warn("Private note orphan cleanup deferred for retry"); }
    }
}
