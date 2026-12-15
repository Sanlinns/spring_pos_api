package com.binhlaig.pos.modules.productcategory;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.modules.product.StockRequestService;
import com.binhlaig.pos.shopfeature.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service @RequiredArgsConstructor
public class CatalogAccess {
    private final AccountContextService accounts;
    private final ShopFeatureService features;
    private final PlanLimitService plans;
    private final StockRequestService locks;
    @Transactional(propagation=Propagation.MANDATORY)
    public AccountContextService.Context owner(Authentication auth,boolean mutation) {
        var actor=accounts.requireOwner(auth);
        if(mutation) locks.lockShop(actor.getShopId());
        plans.assertShopCanUsePos(actor.getShopId());
        features.requireFeature(actor.getShopId(),FeatureKey.PRODUCTS);
        return actor;
    }
}
