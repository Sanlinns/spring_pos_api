package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.auth.AccountPrincipal.AccountType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.*;

public interface NoteShareLinkRepository extends JpaRepository<NoteShareLink, UUID> {
    List<NoteShareLink> findAllByShopIdAndAccountTypeAndAccountIdOrderByCreatedAtDescIdDesc(Long shopId,AccountType type,Long accountId);
    Optional<NoteShareLink> findByTokenHash(String hash);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from NoteShareLink s where s.tokenHash=:hash")
    Optional<NoteShareLink> lockToken(String hash);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from NoteShareLink s where s.id=:id and s.shopId=:shopId and s.accountType=:type and s.accountId=:accountId")
    Optional<NoteShareLink> lockOwned(UUID id,Long shopId,AccountType type,Long accountId);
}
