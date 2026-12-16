package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.UserRepository;
import org.springframework.stereotype.Component;
import org.springframework.security.core.Authentication;
import java.time.*;

/** Uses the existing USER/ADMIN owner rule and the JWT filter's shop/subscription rules. */
@Component
public class NoteShareOwnerPolicy {
    private final AccountContextService accounts;
    private final UserRepository users;
    private final ShopRepository shops;
    public NoteShareOwnerPolicy(AccountContextService accounts,UserRepository users,ShopRepository shops) {
        this.accounts=accounts;this.users=users;this.shops=shops;
    }
    public AccountPrincipal owner(Authentication authentication) {
        var principal=AccountPrincipal.require(authentication);
        if(principal.accountType()!=AccountPrincipal.AccountType.USER) throw NoteShareException.forbidden();
        var context=accounts.requireOwner(authentication);
        if(!active(context.shop())) throw NoteShareException.forbidden();
        return context.principal();
    }
    void validate(NoteShareLink link) {
        if(link.accountType!=AccountPrincipal.AccountType.USER) throw NoteShareException.invalid();
        var owner=users.findById(link.accountId).orElseThrow(NoteShareException::invalid);
        if(owner.getRole()!=Role.ADMIN || !link.shopId.equals(owner.getShopId())) throw NoteShareException.invalid();
        if(!shops.findById(link.shopId).map(this::active).orElse(false)) throw NoteShareException.invalid();
    }
    private boolean active(Shop shop) {
        var status=shop.getStatus();
        return status!=null && status!=ShopStatus.SUSPENDED && status!=ShopStatus.CANCELLED && status!=ShopStatus.EXPIRED
                && (shop.getSubscriptionEndDate()==null || !shop.getSubscriptionEndDate().isBefore(LocalDate.now(ZoneId.of(shop.getTimezone()))));
    }
}
