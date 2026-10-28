package com.binhlaig.pos.factory.costing;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.*;
import java.util.*;

public interface CostingRepository extends JpaRepository<CostingSheet, Long> {
    Optional<CostingSheet> findByIdAndShopId(Long id, Long shopId);
    @Query(value="select cast(pg_advisory_xact_lock(:shop) as text)", nativeQuery=true)
    String lockShop(@Param("shop") Long shop);
    @Query(value="select id from factory_costing_sheets where id=:id and shop_id=:shop for update", nativeQuery=true)
    List<Long> lockSheet(@Param("id") Long id, @Param("shop") Long shop);
    @Query(value="""
        select exists(select 1 from (
          select shop_id,sheet_id,item_id from factory_receivings
          union all select shop_id,sheet_id,item_id from factory_finished_balances
          union all select shop_id,sheet_id,item_id from factory_bulk_balances
          union all select shop_id,sheet_id,item_id from factory_productions
          union all select shop_id,sheet_id,item_id from factory_raw_costing_mappings
          union all select shop_id,sheet_id,null::bigint from factory_raw_receiving_batches
        ) r where shop_id=:shop and sheet_id=:sheet
          and (cast(:item as bigint) is null or item_id=cast(:item as bigint)))
        """, nativeQuery=true)
    boolean referenced(@Param("shop") Long shop, @Param("sheet") Long sheet, @Param("item") Long item);
    @Modifying
    @Query(value="insert into factory_costing_archive_versions(shop_id,sheet_id,version) values(:shop,:sheet,:version)", nativeQuery=true)
    void recordArchiveVersion(@Param("shop") Long shop, @Param("sheet") Long sheet, @Param("version") Long version);
    @Query("select s from CostingSheet s where s.shopId=:shop and s.archived=false and (:status is null or s.status=:status) and lower(s.title) like lower(concat('%',:search,'%'))")
    Page<CostingSheet> search(@Param("shop") Long shop, @Param("status") CostingSheet.Status status,
            @Param("search") String search, Pageable page);
}
