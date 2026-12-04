package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.shopfeature.FeatureKey;
import com.binhlaig.pos.shopfeature.ShopFeatureService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PosPriceOverridePermissionService {
    private final AccountContextService accounts;
    private final ShopFeatureService features;
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Authentication authentication) {
        var owner = owner(authentication);
        return jdbc.queryForList("select staff_id,user_id,allowed,granted_by_user_id,updated_at from pos_price_override_permissions where shop_id=? order by staff_id,user_id", owner.getShopId());
    }

    @Transactional
    public void set(Authentication authentication, Long staffId, Boolean allowed) {
        var owner = owner(authentication);
        if (staffId == null || staffId <= 0 || allowed == null)
            throw new IllegalArgumentException("Positive staff account ID and allowed are required");
        // Same shop lock as checkout: a revocation takes effect before the next sale starts.
        jdbc.queryForList("select 1 from pg_advisory_xact_lock(?)", owner.getShopId());
        var staff = jdbc.queryForList("select id from staff where id=? and shop_id=? for update", staffId, owner.getShopId());
        if (staff.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Staff account not found in this shop");
        jdbc.update("""
            insert into pos_price_override_permissions(shop_id,staff_id,allowed,granted_by_user_id,updated_at)
            values(?,?,?,?,current_timestamp) on conflict(shop_id,staff_id) do update
            set allowed=excluded.allowed,granted_by_user_id=excluded.granted_by_user_id,updated_at=excluded.updated_at
            """, owner.getShopId(), staffId, allowed, owner.getUserId());
    }

    @Transactional
    public void setUser(Authentication authentication, Long userId, Boolean allowed) {
        var owner = owner(authentication);
        if (userId == null || userId <= 0 || allowed == null)
            throw new IllegalArgumentException("Positive user account ID and allowed are required");
        jdbc.queryForList("select 1 from pg_advisory_xact_lock(?)", owner.getShopId());
        var users = jdbc.queryForList("select id from users where id=? and shop_id=? and roles='CASHIER' for update", userId, owner.getShopId());
        if (users.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cashier user account not found in this shop");
        jdbc.update("""
            insert into pos_price_override_permissions(shop_id,user_id,allowed,granted_by_user_id,updated_at)
            values(?,?,?,?,current_timestamp) on conflict(shop_id,user_id) do update
            set allowed=excluded.allowed,granted_by_user_id=excluded.granted_by_user_id,updated_at=excluded.updated_at
            """, owner.getShopId(), userId, allowed, owner.getUserId());
    }

    private AccountContextService.Context owner(Authentication authentication) {
        var owner = accounts.requireOwner(authentication);
        features.requireFeature(owner.getShopId(), owner.getShopCode(), FeatureKey.POS_REGISTER);
        return owner;
    }
}
