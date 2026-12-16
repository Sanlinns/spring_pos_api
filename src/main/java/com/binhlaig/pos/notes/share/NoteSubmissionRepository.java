package com.binhlaig.pos.notes.share;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface NoteSubmissionRepository extends JpaRepository<NoteSubmission,UUID> {
    Optional<NoteSubmission> findByShareLinkIdAndRequestId(UUID shareLinkId,UUID requestId);
}
