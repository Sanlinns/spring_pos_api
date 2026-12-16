package com.binhlaig.pos.notes;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import java.util.List;

/** A deletion intent commits with metadata changes; bytes are removed only after commit. */
@Component
public class NoteImageCleanup {
    private static final Logger LOG = LoggerFactory.getLogger(NoteImageCleanup.class);
    private final JdbcTemplate jdbc;
    private final NoteImageStorage storage;
    private final TransactionTemplate retryTransaction;

    public NoteImageCleanup(JdbcTemplate jdbc, NoteImageStorage storage, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.storage = storage;
        retryTransaction = new TransactionTemplate(manager);
        retryTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    void rollbackUpload(String key) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try { storage.delete(key); }
                    catch (RuntimeException ex) { LOG.warn("Private note upload rollback cleanup deferred"); }
                }
            }
        });
    }

    void queue(List<String> keys) {
        if (keys.isEmpty()) return;
        for (String key : keys) jdbc.update("INSERT INTO note_image_deletions(storage_key) VALUES (?) ON CONFLICT DO NOTHING", key);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { drain(); }
        });
    }

    public void drain() {
        try {
            List<String> keys = jdbc.queryForList("SELECT storage_key FROM note_image_deletions ORDER BY created_at LIMIT 100", String.class);
            for (String key : keys) {
                try {
                    retryTransaction.executeWithoutResult(status -> {
                        // Row-level locking lets multiple backend instances safely retry the same queue.
                        var locked = jdbc.queryForList("SELECT storage_key FROM note_image_deletions WHERE storage_key=? FOR UPDATE SKIP LOCKED", String.class, key);
                        if (locked.isEmpty()) return;
                        storage.delete(key);
                        jdbc.update("DELETE FROM note_image_deletions WHERE storage_key=?", key);
                    });
                } catch (RuntimeException ex) { LOG.warn("Private note image deletion deferred for retry"); }
            }
        } catch (RuntimeException ex) { LOG.warn("Private note image cleanup queue temporarily unavailable"); }
    }
}
