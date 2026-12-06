package com.binhlaig.pos.receipt.repository;

import com.binhlaig.pos.receipt.entity.PosReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface PosReceiptRepository extends JpaRepository<PosReceipt, Long> {

    // New events use exact shop-local month boundaries expressed as instants.
    // Legacy records retain their original calendar interpretation pending an audited backfill.
    @org.springframework.data.jpa.repository.Query("""
        select count(r) from PosReceipt r where r.shopId = :shopId and
        ((r.createdAtUtc >= :start and r.createdAtUtc < :end) or
         (r.createdAtUtc is null and r.createdAt >= :legacyStart and r.createdAt < :legacyEnd))
        """)
    long countEventsDuring(Long shopId, java.time.Instant start, java.time.Instant end,
                           LocalDateTime legacyStart, LocalDateTime legacyEnd);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select r from PosReceipt r where r.receiptNo = :receiptNo and r.shopId = :shopId")
    Optional<PosReceipt> findForVoid(String receiptNo, Long shopId);

    Optional<PosReceipt> findByReceiptNo(String receiptNo);

    Optional<PosReceipt> findByReceiptNoAndShopId(String receiptNo, Long shopId);

    List<PosReceipt> findByCreatedByUserIdOrderByCreatedAtDesc(Long createdByUserId);
    List<PosReceipt> findByShopIdAndCreatedByUserIdOrderByCreatedAtDesc(Long shopId, Long userId);
    List<PosReceipt> findByShopIdAndCreatedByStaffIdOrderByCreatedAtDesc(Long shopId, Long staffId);

    List<PosReceipt> findByShopIdOrderByCreatedAtDesc(Long shopId);

    long countByShopIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(Long shopId, LocalDateTime start, LocalDateTime end);

    long countByShopIdAndCreatedAtBetween(Long shopId, LocalDateTime start, LocalDateTime end);
}
