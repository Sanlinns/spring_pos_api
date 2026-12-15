package com.binhlaig.pos.modules.productmaster;
import com.binhlaig.pos.modules.productmaster.dto.ProductMasterResponse;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;
public interface ProductMasterRepository extends JpaRepository<ProductMaster,Long> {
    Optional<ProductMaster> findByIdAndShopId(Long id,Long shopId);
    boolean existsByShopIdAndCategoryId(Long shopId,Long categoryId);
    boolean existsByShopIdAndCategoryIdAndActiveTrue(Long shopId,Long categoryId);
    @Query(value="""
        select new com.binhlaig.pos.modules.productmaster.dto.ProductMasterResponse(m.id,m.shopId,m.productName,m.unit,m.categoryId,c.code,c.name,m.productType,m.imagePath,m.note,m.active,m.version,m.createdAt,m.updatedAt)
        from ProductMaster m join ProductCategory c on c.id=m.categoryId and c.shopId=m.shopId
        where m.shopId=:shop and (:category is null or m.categoryId=:category)
          and (:active is null or (m.active=:active and (:active=false or c.active=true)))
          and (lower(m.productName) like lower(concat('%',:search,'%')) or lower(c.name) like lower(concat('%',:search,'%')) or lower(c.code) like lower(concat('%',:search,'%')))
        """,countQuery="""
        select count(m) from ProductMaster m join ProductCategory c on c.id=m.categoryId and c.shopId=m.shopId
        where m.shopId=:shop and (:category is null or m.categoryId=:category)
          and (:active is null or (m.active=:active and (:active=false or c.active=true)))
          and (lower(m.productName) like lower(concat('%',:search,'%')) or lower(c.name) like lower(concat('%',:search,'%')) or lower(c.code) like lower(concat('%',:search,'%')))
        """)
    Page<ProductMasterResponse> search(Long shop,String search,Long category,Boolean active,Pageable pageable);
}
