package com.binhlaig.pos.modules.sheet.repository;
import com.binhlaig.pos.modules.sheet.entity.Workbook;
import com.binhlaig.pos.modules.sheet.dto.WorkbookSummaryResponse;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.domain.*;
import java.util.*;
public interface WorkbookRepository extends JpaRepository<Workbook, UUID> {
 @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_READ)
 @Query("select w from Workbook w where w.id=:id and w.ownerId=:owner and w.deletedAt is null")
 Optional<Workbook> lockActiveOwnedForSharing(UUID id,String owner);
 // All operations touching both tables lock workbook first, then share rows.
 @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @Query("select w from Workbook w where w.id=:id and w.ownerId=:owner")
 Optional<Workbook> lockOwned(UUID id,String owner);
 @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @Query("select w from Workbook w where w.id=:id")
 Optional<Workbook> lockById(UUID id);
 Optional<Workbook> findByIdAndOwnerId(UUID id, String ownerId);
 @Query("""
 select new com.binhlaig.pos.modules.sheet.dto.WorkbookSummaryResponse(
 w.id,w.name,w.starred,w.revision,w.createdAt,w.updatedAt,w.lastOpenedAt,w.deletedAt)
 from Workbook w where w.ownerId=:owner
 and ((:trash=true and w.deletedAt is not null) or (:trash=false and w.deletedAt is null))
 and (:starred=false or w.starred=true)
 and (:recent=false or w.lastOpenedAt is not null)
 and lower(w.name) like lower(concat('%',:search,'%')) escape '!'
 """)
 Page<WorkbookSummaryResponse> list(String owner, boolean trash, boolean starred, boolean recent, String search, Pageable pageable);
}