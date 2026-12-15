package com.binhlaig.pos.modules.productmaster;

import com.binhlaig.pos.modules.product.ProductType;
import com.binhlaig.pos.modules.productcategory.*;
import com.binhlaig.pos.modules.productmaster.dto.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor @Transactional
public class ProductMasterService {
    private final ProductMasterRepository masters;
    private final ProductCategoryService categories;
    private final CatalogAccess access;
    private final CatalogImages images;
    private ProductMaster require(long shop,long id) {
        return masters.findByIdAndShopId(id,shop).orElseThrow(()->CatalogException.missing("PRODUCT_MASTER_NOT_FOUND","Product master not found in this shop"));
    }
    private ProductCategory activeCategory(long shop,long id) {
        var c=categories.require(shop,id);
        if(!c.isActive()) throw CatalogException.conflict("PRODUCT_CATEGORY_INACTIVE","Select an active category");
        return c;
    }
    public ProductMasterResponse get(Authentication auth,long id) {
        long shop=access.owner(auth,false).getShopId(); var m=require(shop,id);
        return ProductMasterResponse.from(m,categories.require(shop,m.getCategoryId()));
    }
    public Page<ProductMasterResponse> list(Authentication auth,int page,int size,String search,Long categoryId,Boolean active) {
        long shop=access.owner(auth,false).getShopId();
        if(categoryId!=null) categories.require(shop,categoryId);
        return masters.search(shop,CatalogRules.search(search),categoryId,active,CatalogRules.page(page,size));
    }
    /** Called inside the product transaction; the shop lock remains held through stock initialization. */
    public ProductMasterResponse selectForProduct(Authentication auth,long id) {
        long shop=access.owner(auth,true).getShopId(); var m=require(shop,id);
        if(!m.isActive()) throw CatalogException.conflict("PRODUCT_MASTER_INACTIVE","Select an active product master");
        return ProductMasterResponse.from(m,activeCategory(shop,m.getCategoryId()));
    }
    public String saveProductImage(org.springframework.web.multipart.MultipartFile image) { return images.save(image); }
    public ProductMasterResponse create(Authentication auth,ProductMasterCreateRequest r) {
        long shop=access.owner(auth,true).getShopId(); var c=activeCategory(shop,r.categoryId());
        var m=new ProductMaster(); m.setShopId(shop); m.setCategoryId(c.getId());
        m.setProductName(CatalogRules.required(r.productName(),255,"productName")); m.setUnit(CatalogRules.required(r.unit(),30,"unit"));
        m.setProductType(r.productType()==null ? ProductType.OTHER : r.productType()); m.setNote(r.note()); m.setImagePath(images.save(r.image()));
        return save(m,c);
    }
    public ProductMasterResponse update(Authentication auth,long id,ProductMasterUpdateRequest r) {
        long shop=access.owner(auth,true).getShopId(); var m=require(shop,id);
        if(r.version()==null || !r.version().equals(m.getVersion()))
            throw CatalogException.conflict("PRODUCT_MASTER_VERSION_CONFLICT","Master changed; reload it before editing");
        var c=activeCategory(shop,r.categoryId());
        if(Boolean.TRUE.equals(r.removeImage()) && r.image()!=null && !r.image().isEmpty())
            throw CatalogException.invalid("INVALID_PRODUCT_IMAGE","removeImage and replacement image cannot be combined");
        m.setCategoryId(c.getId()); m.setProductName(CatalogRules.required(r.productName(),255,"productName"));
        m.setUnit(CatalogRules.required(r.unit(),30,"unit"));
        if(r.productType()!=null) m.setProductType(r.productType());
        m.setNote(r.note());
        if(Boolean.TRUE.equals(r.removeImage())) m.setImagePath(null);
        else if(r.image()!=null && !r.image().isEmpty()) m.setImagePath(images.save(r.image()));
        return save(m,c);
    }
    public ProductMasterResponse availability(Authentication auth,long id,boolean active) {
        long shop=access.owner(auth,true).getShopId(); var m=require(shop,id);
        var c=active ? activeCategory(shop,m.getCategoryId()) : categories.require(shop,m.getCategoryId());
        m.setActive(active); return save(m,c);
    }
    private ProductMasterResponse save(ProductMaster m,ProductCategory c) {
        try { return ProductMasterResponse.from(masters.saveAndFlush(m),c); }
        catch(DataIntegrityViolationException ex) { CatalogRules.duplicate(ex,"PRODUCT_MASTER_DUPLICATE"); throw ex; }
    }
}
