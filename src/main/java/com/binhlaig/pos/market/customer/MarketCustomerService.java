package com.binhlaig.pos.market.customer;
import com.binhlaig.pos.market.security.MarketIdentity;
import com.binhlaig.pos.market.config.MarketSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service @RequiredArgsConstructor
public class MarketCustomerService {
    private final MarketCustomerRepository customers;
    private final MarketSettings settings;
    @Transactional public MarketCustomer sync(Authentication auth) {
        settings.requireAvailable();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof MarketIdentity i) || !i.scope().equals("customer"))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Customer assertion required");
        return customers.sync((MarketIdentity)auth.getPrincipal());
    }
}
