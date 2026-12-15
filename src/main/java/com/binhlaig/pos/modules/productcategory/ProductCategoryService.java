package com.binhlaig.pos.modules.productcategory;

import com.binhlaig.pos.modules.product.ProductRepository;
import com.binhlaig.pos.modules.productmaster.ProductMasterRepository;
import com.binhlaig.pos.modules.productcategory.dto.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor @Transactional
public class ProductCategoryService {
    private final ProductCategoryRepository categories;
    private final ProductMasterRepository masters;
    private final ProductRepository products;
    private final CatalogAccess access;
    public ProductCategory require(long shop,long id) {
        return categories.findByIdAndShopId(id,shop).orElseThrow(()->CatalogException.missing("PRODUCT_CATEGORY_NOT_FOUND","Category not found in this shop"));
    }
    public ProductCategoryResponse get(Authentication auth,long id) { return ProductCategoryResponse.from(require(access.owner(auth,false).getShopId(),id)); }
    public Page<ProductCategoryResponse> list(Authentication auth,int page,int size,String search,Boolean active) {
        return categories.search(access.owner(auth,false).getShopId(),CatalogRules.search(search),active,CatalogRules.page(page,size)).map(ProductCategoryResponse::from);
    }
    public ProductCategoryResponse create(Authentication auth,ProductCategoryCreateRequest r) {
        var actor=access.owner(auth,true); var c=new ProductCategory();
        c.setShopId(actor.getShopId()); c.setCreatedByUserId(actor.getUserId());
        c.setCode(CatalogRules.code(r.code()));
        c.setName(CatalogRules.required(r.name(),120,"name")); c.setDescription(r.description());
        c.setActive(r.active()==null || r.active()); return save(c);
    }
    public ProductCategoryResponse update(Authentication auth,long id,ProductCategoryUpdateRequest r) {
        long shop=access.owner(auth,true).getShopId(); var c=require(shop,id);
        if(r.code()!=null) {
            String code=CatalogRules.code(r.code());
            if(!code.equals(c.getCode()) && (masters.existsByShopIdAndCategoryId(shop,id) || products.existsByShopIdAndCategory(shop,c.getCode())))
                throw CatalogException.conflict("PRODUCT_CATEGORY_IN_USE","A used category code cannot be changed");
            c.setCode(code);
        }
        if(r.active()!=null) active(c,r.active());
        c.setName(CatalogRules.required(r.name(),120,"name")); c.setDescription(r.description()); return save(c);
    }
    public ProductCategoryResponse availability(Authentication auth,long id,boolean active) {
        var c=require(access.owner(auth,true).getShopId(),id); active(c,active); return save(c);
    }
    private void active(ProductCategory c,boolean active) {
        if(!active && masters.existsByShopIdAndCategoryIdAndActiveTrue(c.getShopId(),c.getId()))
            throw CatalogException.conflict("PRODUCT_CATEGORY_IN_USE","Deactivate or reassign active masters first");
        c.setActive(active);
    }
    private ProductCategoryResponse save(ProductCategory c) {
        try { return ProductCategoryResponse.from(categories.saveAndFlush(c)); }
        catch(DataIntegrityViolationException ex) { CatalogRules.duplicate(ex,"PRODUCT_CATEGORY_DUPLICATE"); throw ex; }
    }
}
