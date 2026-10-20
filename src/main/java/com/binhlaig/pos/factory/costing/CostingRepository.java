package com.binhlaig.pos.factory.costing;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.*;
import java.util.*;

public interface CostingRepository extends JpaRepository<CostingSheet, Long> {
    Optional<CostingSheet> findByIdAndShopId(Long id, Long shopId);
    @Query("select s from CostingSheet s where s.shopId=:shop and (:status is null or s.status=:status) and lower(s.title) like lower(concat('%',:search,'%'))")
    Page<CostingSheet> search(@Param("shop") Long shop, @Param("status") CostingSheet.Status status,
            @Param("search") String search, Pageable page);
}
