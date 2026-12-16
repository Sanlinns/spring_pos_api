package com.binhlaig.pos.notes;
import com.binhlaig.pos.auth.AccountPrincipal.AccountType;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface NoteRepository extends JpaRepository<Note,UUID> {
 @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @org.springframework.data.jpa.repository.Query("select n from Note n where n.id=:id and n.shopId=:shopId and n.accountType=:type and n.accountId=:accountId")
 Optional<Note> lockOwned(UUID id, Long shopId, AccountType type, Long accountId);
 List<Note> findAllByShopIdAndAccountTypeAndAccountIdOrderByUpdatedAtDescIdDesc(Long shopId,AccountType type,Long accountId);
 Optional<Note> findByIdAndShopIdAndAccountTypeAndAccountId(UUID id,Long shopId,AccountType type,Long accountId);
}
