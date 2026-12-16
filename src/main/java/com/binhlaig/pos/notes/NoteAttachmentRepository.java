package com.binhlaig.pos.notes;

import com.binhlaig.pos.auth.AccountPrincipal.AccountType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.Instant;
import java.util.*;

public interface NoteAttachmentRepository extends JpaRepository<NoteAttachment, UUID> {
    List<NoteAttachment> findAllByNoteIdAndShopIdAndAccountTypeAndAccountIdOrderByCreatedAtAscIdAsc(
            UUID noteId, Long shopId, AccountType type, Long accountId);
    Optional<NoteAttachment> findByIdAndNoteIdAndShopIdAndAccountTypeAndAccountId(
            UUID id, UUID noteId, Long shopId, AccountType type, Long accountId);
    long countByNoteIdAndShopIdAndAccountTypeAndAccountId(UUID noteId, Long shopId, AccountType type, Long accountId);
    boolean existsByStorageKey(String key);
    List<NoteAttachment> findByCreatedAtBeforeOrderByCreatedAtAscIdAsc(Instant cutoff, Pageable page);
}
