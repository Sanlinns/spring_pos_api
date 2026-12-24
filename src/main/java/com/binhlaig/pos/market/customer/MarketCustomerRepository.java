package com.binhlaig.pos.market.customer;
import com.binhlaig.pos.market.security.MarketIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.Map;

@Repository @RequiredArgsConstructor
public class MarketCustomerRepository {
    private final NamedParameterJdbcTemplate jdbc;
    public MarketCustomer sync(MarketIdentity identity) {
        return jdbc.queryForObject("""
            INSERT INTO market_customers(auth_subject,email,display_name) VALUES(:subject,:email,:name)
            ON CONFLICT(auth_subject) DO UPDATE SET email=EXCLUDED.email,display_name=EXCLUDED.display_name,updated_at=now()
            RETURNING id,email,display_name
            """,Map.of("subject",identity.subject(),"email",identity.email(),"name",identity.name()),
            (r,i)->new MarketCustomer(r.getString("id"),r.getString("display_name"),r.getString("email")));
    }
}
