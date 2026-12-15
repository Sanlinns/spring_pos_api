package com.binhlaig.pos.modules.productcategory;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;
public interface ProductCategoryRepository extends JpaRepository<ProductCategory,Long> {
    Optional<ProductCategory> findByIdAndShopId(Long id,Long shopId);
    @Query("select c from ProductCategory c where c.shopId=:shop and (:active is null or c.active=:active) and (lower(c.code) like lower(concat('%',:search,'%')) or lower(c.name) like lower(concat('%',:search,'%')))")
    Page<ProductCategory> search(Long shop,String search,Boolean active,Pageable pageable);
}
