package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.modules.product.Product;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Set;

/** Owner authority and live account grants are shop-scoped; client role claims never grant access. */
@Service
@RequiredArgsConstructor
public class PosPriceOverridePolicy {
    public static final String PERMISSION = "POS_PRICE_OVERRIDE";
    private final AccountContextService accounts;
    private final Environment environment;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public record Access(Long shopId, String accountType, Long accountId, boolean owner,
                         boolean enabled, boolean allowed, String reason, String source) {}

    public Access inspect(org.springframework.security.core.Authentication authentication) {
        return access(accounts.resolve(authentication));
    }

    private Access access(AccountContextService.Context actor) {
        String prefix = "pos.receipts.shops." + actor.getShopId() + ".price-override.";
        boolean owner = actor.principal().accountType() == AccountPrincipal.AccountType.USER && "ADMIN".equals(actor.getRole());
        boolean enabled = environment.getProperty(prefix + "enabled", Boolean.class, true);
        String source = owner ? "OWNER" : "NONE";
        boolean granted = owner;
        if (!owner) {
            boolean staff = actor.principal().accountType() == AccountPrincipal.AccountType.STAFF;
            var grants = jdbc.queryForList("select allowed from pos_price_override_permissions where shop_id=? and "
                    + (staff ? "staff_id" : "user_id") + "=?", Boolean.class, actor.getShopId(), actor.principal().accountId());
            if (!grants.isEmpty()) {
                granted = Boolean.TRUE.equals(grants.getFirst());
                source = granted ? "DATABASE_GRANT" : "DATABASE_REVOKED";
            } else if (staff && Arrays.stream(environment.getProperty(prefix + "staff-ids", "").split(","))
                    .map(String::trim).anyMatch(id -> id.equals(String.valueOf(actor.getStaffId())))) {
                granted = true;
                source = "CONFIG_ALLOWLIST";
            }
        }
        String reason = !Set.of("SUPERMARKET", "MINI_SHOP", "FASHION", "FRUIT", "BOTH").contains(String.valueOf(actor.shop().getBusinessType()))
                ? "BUSINESS_TYPE_NOT_SUPPORTED" : !enabled ? "SHOP_DISABLED" : !granted
                ? ("DATABASE_REVOKED".equals(source) ? "PERMISSION_REVOKED" : "ACCOUNT_GRANT_REQUIRED") : "ALLOWED";
        return new Access(actor.getShopId(), actor.principal().accountType().name(), actor.principal().accountId(), owner,
                enabled, "ALLOWED".equals(reason), reason, source);
    }

    public AccountContextService.Context authorize(Product product, BigDecimal requestedPrice) {
        return authorize(product, requestedPrice, "max-unit-price");
    }

    public AccountContextService.Context authorizeLineTotal(Product product, BigDecimal amount, BigDecimal quantity) {
        // Compare without division or rounding so a ceiling cannot be bypassed by a rounded unit price.
        var actor = authorize(product, amount, "max-line-total");
        BigDecimal unitMaximum = maximum("pos.receipts.shops." + actor.getShopId() + ".price-override.max-unit-price");
        if (amount.compareTo(unitMaximum.multiply(quantity)) > 0)
            throw invalid("Effective selling price exceeds configured business limit");
        return actor;
    }

    private AccountContextService.Context authorize(Product product, BigDecimal requestedPrice, String limit) {
        var actor = accounts.resolve(SecurityContextHolder.getContext().getAuthentication());
        if (!actor.getShopId().equals(product.getShopId()))
            throw denied("PRODUCT_SHOP_MISMATCH");
        var access = access(actor);
        if (!access.allowed()) throw denied(access.reason());
        String prefix = "pos.receipts.shops." + actor.getShopId() + ".price-override.";
        BigDecimal maximum = maximum(prefix + limit);
        if (requestedPrice.compareTo(maximum) > 0)
            throw invalid("Selling price exceeds configured business limit");
        return actor;
    }

    private BigDecimal maximum(String key) {
        BigDecimal maximum = environment.getProperty(key, BigDecimal.class, new BigDecimal("9999999999999.99"));
        if (maximum.signum() <= 0 || maximum.stripTrailingZeros().scale() > 2
                || maximum.compareTo(new BigDecimal("9999999999999.99")) > 0)
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Invalid price override policy configuration");
        return maximum;
    }

    private ReceiptPricingException invalid(String message) {
        return new ReceiptPricingException(HttpStatus.BAD_REQUEST, "INVALID_CUSTOM_PRICE", message);
    }

    private ReceiptPricingException denied(String reason) {
        var error = new ReceiptPricingException(HttpStatus.FORBIDDEN, "PRICE_OVERRIDE_NOT_ALLOWED",
                PERMISSION + " permission required: " + reason);
        error.setPermissionReason(reason);
        return error;
    }
}
