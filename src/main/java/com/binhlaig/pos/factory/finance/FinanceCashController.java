package com.binhlaig.pos.factory.finance;

import com.binhlaig.pos.admin.ShopRepository;
import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.auth.Role;
import com.binhlaig.pos.common.ShopTime;
import com.binhlaig.pos.factory.receiving.ReceivingBulkSupport;
import com.binhlaig.pos.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/factory/finance/cash")
public class FinanceCashController {
    private static final Set<String> ACCOUNTS = Set.of("DRAWER", "SAFE", "BANK");
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final UserRepository users;
    private final ShopRepository shops;

    public record Entry(UUID id, LocalDate date, String kind, String fromAccount, String toAccount, String sourceId,
                        String currency, String amount, String note) {}

    private AccountPrincipal owner(Authentication auth) {
        var p = AccountPrincipal.require(auth);
        if (p.requireUser(users).getRole() != Role.ADMIN ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN")) ||
                !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(() -> error(HttpStatus.FORBIDDEN, "Shop unavailable")).getBusinessType())) {
            throw error(HttpStatus.FORBIDDEN, "Factory owner required");
        }
        return p;
    }

    private LocalDate today(long shop) {
        return LocalDate.now(ZoneId.of(ShopTime.validate(shops.findById(shop).orElseThrow().getTimezone())));
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Object read(Authentication auth,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        long shop = owner(auth).shopId();
        var currentDay = today(shop);
        var day = date == null ? currentDay : date;
        var snapshot = db.queryForList("""
            SELECT b.currency,b.account,b.opening::text,b.closing::text
            FROM factory_cash_close_balances b JOIN factory_finance_closes c
              ON c.shop_id=b.shop_id AND c.id=b.close_id
            WHERE b.shop_id=? AND c.period_type='DAY' AND c.period_start=?
            ORDER BY b.currency,b.account
            """, shop, day);
        var entries = db.queryForList("""
            SELECT id,kind,from_account AS "fromAccount",to_account AS "toAccount",source_id AS "sourceId",
                   currency,amount::text,note
            FROM factory_cash_entries WHERE shop_id=? AND business_date=?
            ORDER BY created_at DESC,id
            """, shop, day);
        var state = new LinkedHashMap<String,Object>();
        state.put("date", day.toString());
        state.put("today", currentDay.toString());
        state.put("canPost", day.equals(currentDay) && !closed(shop, day));
        state.put("balances", db.queryForList("""
            SELECT currency,account,sum(amount)::text AS balance FROM factory_cash_movements
            WHERE shop_id=? GROUP BY currency,account ORDER BY currency,account
            """, shop));
        state.put("entries", entries);
        state.put("snapshot", snapshot);
        return state;
    }

    @PostMapping
    @Transactional
    public Object post(Authentication auth, @RequestBody Entry entry) {
        var principal = owner(auth);
        long shop = principal.shopId();
        var amount = validate(entry);
        db.queryForObject("select pg_advisory_xact_lock(?)", Object.class, shop);

        var existing = db.queryForList("""
            SELECT business_date,kind,from_account,to_account,source_id,currency,amount,note
            FROM factory_cash_entries WHERE shop_id=? AND id=?
            """, shop, entry.id());
        if (!existing.isEmpty()) {
            var old = existing.getFirst();
            if (!entry.date().toString().equals(old.get("business_date").toString()) ||
                    !java.util.Objects.equals(old.get("kind"), entry.kind()) ||
                    !java.util.Objects.equals(old.get("from_account"), entry.fromAccount()) ||
                    !java.util.Objects.equals(old.get("to_account"), entry.toAccount()) ||
                    !java.util.Objects.equals(old.get("source_id"), entry.sourceId()) ||
                    !java.util.Objects.equals(old.get("currency"), entry.currency()) ||
                    !java.util.Objects.equals(old.get("note"), entry.note()) ||
                    ((BigDecimal) old.get("amount")).compareTo(amount) != 0) {
                throw error(HttpStatus.CONFLICT, "Transaction ID payload changed");
            }
            return Map.of("id", entry.id());
        }

        var day = today(shop);
        if (!day.equals(entry.date())) throw error(HttpStatus.CONFLICT, "Business date changed; reload before posting");
        if (closed(shop, day)) throw error(HttpStatus.CONFLICT, "Today's cash book is closed");
        if (entry.kind().equals("OPENING") && Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM factory_cash_movements WHERE shop_id=? AND currency=? AND account=?)
            """, Boolean.class, shop, entry.currency(), entry.toAccount()))) {
            throw error(HttpStatus.CONFLICT, "Account already has transactions");
        }
        if (entry.sourceId() != null) {
            var cap = sourceAmount(shop, entry);
            var paid = db.queryForObject("""
                SELECT COALESCE(sum(amount),0) FROM factory_cash_entries WHERE shop_id=? AND kind=? AND source_id=?
                """, BigDecimal.class, shop, entry.kind(), entry.sourceId());
            if (paid.add(amount).compareTo(cap) > 0) throw error(HttpStatus.CONFLICT, "Amount exceeds remaining order or purchase value");
        }
        if (entry.fromAccount() != null) {
            var balance = db.queryForObject("""
                SELECT COALESCE(sum(amount),0) FROM factory_cash_movements WHERE shop_id=? AND currency=? AND account=?
                """, BigDecimal.class, shop, entry.currency(), entry.fromAccount());
            if (balance.compareTo(amount) < 0) throw error(HttpStatus.CONFLICT, "Insufficient account balance");
        }

        db.update("""
            INSERT INTO factory_cash_entries(shop_id,id,business_date,kind,from_account,to_account,source_id,currency,amount,note,created_by)
            VALUES(?,?,?,?,?,?,?,?,?,?,?)
            """, shop, entry.id(), day, entry.kind(), entry.fromAccount(), entry.toAccount(), entry.sourceId(),
                entry.currency(), amount, entry.note(), principal.accountId());
        return Map.of("id", entry.id());
    }

    private boolean closed(long shop, LocalDate day) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM factory_finance_closes WHERE shop_id=? AND period_type='DAY' AND period_start=?)
            """, Boolean.class, shop, day));
    }

    private BigDecimal sourceAmount(long shop, Entry entry) {
        if (entry.kind().equals("RECEIPT")) {
            UUID id;
            try { id = UUID.fromString(entry.sourceId()); }
            catch (IllegalArgumentException ex) { throw error(HttpStatus.BAD_REQUEST, "Invalid Order ID"); }
            if (!id.toString().equals(entry.sourceId())) throw error(HttpStatus.BAD_REQUEST, "Use the original Order ID");
            var rows = db.queryForList("""
                SELECT document->>'total' AS total FROM factory_orders
                WHERE shop_id=? AND id=? AND status='CONFIRMED' AND deleted_at IS NULL AND document->>'currency'=?
                """, shop, id, entry.currency());
            if (rows.isEmpty()) throw error(HttpStatus.NOT_FOUND, "Order or currency unavailable");
            try { return new BigDecimal((String) rows.getFirst().get("total")); }
            catch (RuntimeException ex) { throw error(HttpStatus.CONFLICT, "Order amount unavailable"); }
        }
        long id;
        try { id = Long.parseLong(entry.sourceId()); }
        catch (NumberFormatException ex) { throw error(HttpStatus.BAD_REQUEST, "Invalid Receiving ID"); }
        if (id <= 0 || !Long.toString(id).equals(entry.sourceId())) throw error(HttpStatus.BAD_REQUEST, "Use the original Receiving ID");
        var rows = db.queryForList("""
            SELECT d.package_count,r.snapshot::text AS snapshot
            FROM factory_receivings r JOIN factory_bulk_receipt_details d ON r.shop_id=d.shop_id AND r.id=d.receiving_id
            WHERE r.shop_id=? AND r.id=? AND r.status='CONFIRMED' AND r.stock_kind='BULK' AND r.currency=?
            """, shop, id, entry.currency());
        if (rows.isEmpty()) throw error(HttpStatus.NOT_FOUND, "Bulk Receiving or currency unavailable");
        try {
            var row = rows.getFirst();
            JsonNode bulk = json.readTree((String) row.get("snapshot")).path("bulk");
            return ReceivingBulkSupport.total((BigDecimal) row.get("package_count"), bulk, "purchaseCostPerPackage");
        } catch (Exception ex) {
            throw error(HttpStatus.CONFLICT, "Receiving purchase value unavailable");
        }
    }

    private BigDecimal validate(Entry entry) {
        if (entry == null || entry.id() == null || entry.date() == null || entry.kind() == null ||
                entry.currency() == null || !entry.currency().matches("[A-Z]{3}") || entry.amount() == null ||
                !entry.amount().matches("[0-9]{1,24}(\\.[0-9]{1,6})?") ||
                entry.note() == null || entry.note().length() > 250) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid cash transaction");
        }
        var amount = new BigDecimal(entry.amount());
        boolean from = entry.fromAccount() != null && ACCOUNTS.contains(entry.fromAccount());
        boolean to = entry.toAccount() != null && ACCOUNTS.contains(entry.toAccount());
        boolean linked = entry.sourceId() != null && !entry.sourceId().isBlank() && entry.sourceId().length() <= 36;
        boolean valid = switch (entry.kind()) {
            case "OPENING" -> entry.fromAccount() == null && to && entry.sourceId() == null;
            case "RECEIPT" -> entry.fromAccount() == null && to && linked;
            case "PAYMENT" -> from && entry.toAccount() == null && linked;
            case "TRANSFER" -> from && to && !entry.fromAccount().equals(entry.toAccount()) && entry.sourceId() == null;
            case "OWNER_DRAW" -> from && entry.toAccount() == null && entry.sourceId() == null;
            default -> false;
        };
        if (!valid || amount.signum() <= 0) throw error(HttpStatus.BAD_REQUEST, "Invalid account or amount");
        return amount;
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleStatus(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of(
                "message", error.getReason() == null ? "Cash operation unavailable" : error.getReason()));
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
