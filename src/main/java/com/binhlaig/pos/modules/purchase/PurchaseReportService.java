package com.binhlaig.pos.modules.purchase;

import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.common.ShopTime;
import com.fasterxml.jackson.databind.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;

@Service @RequiredArgsConstructor @Transactional(readOnly=true)
public class PurchaseReportService {
    private final JdbcTemplate db;
    private final PurchaseStore store;
    private final AccountContextService accounts;
    private final ShopTime time;
    private final ObjectMapper mapper;
    public List<JsonNode> outstanding(Authentication auth) { return outstanding(accounts.requireOwner(auth).getShopId()); }
    private List<JsonNode> outstanding(long shop) {
        // Registered suppliers group by identity; local-market names remain separate snapshots.
        return store.rows("""
            select supplier_id,case when supplier_id is null then supplier_name_snapshot else null end as local_supplier_name,
                currency,sum(grand_total) as purchase_value,sum(paid_amount) as paid_amount,sum(outstanding_amount) as outstanding_amount,
                sum(returned_amount) as returned_amount,sum(refunded_amount) as refunded_amount,sum(refund_due_amount) as refund_due_amount
            from purchases where shop_id=? and status in ('CONFIRMED','PARTIALLY_RETURNED','RETURNED')
            group by supplier_id,case when supplier_id is null then supplier_name_snapshot else null end,currency
            having sum(outstanding_amount)>0 or sum(refund_due_amount)>0 order by sum(outstanding_amount) desc
            """,shop);
    }
    public List<JsonNode> period(Authentication auth,LocalDate from,LocalDate to,boolean monthly) {
        long shop=accounts.requireOwner(auth).getShopId();
        LocalDate today=time.workDate(shop,Instant.now());
        from=from==null ? today.withDayOfMonth(1) : from; to=to==null ? today : to;
        range(from,to);
        String bucket=monthly ? "date_trunc('month',purchase_date)::date" : "purchase_date";
        return store.rows("select "+bucket+" as period,currency,count(*) as purchase_count,sum(grand_total) as purchase_total from purchases where shop_id=? and status in ('CONFIRMED','PARTIALLY_RETURNED','RETURNED') and purchase_date between ? and ? group by 1,currency order by 1",shop,from,to);
    }
    private static void range(LocalDate from,LocalDate to) {
        if(from.isAfter(to) || java.time.temporal.ChronoUnit.DAYS.between(from,to)>3660)
            throw PurchaseException.invalid("PURCHASE_INVALID_DATE","Report range must be ordered and at most 3660 days");
    }
    public JsonNode summary(Authentication auth,LocalDate from,LocalDate to) {
        var actor=accounts.requireOwner(auth);
        long shop=actor.getShopId();
        LocalDate today=time.workDate(shop,Instant.now()), month=today.withDayOfMonth(1);
        from=from==null ? month : from; to=to==null ? today : to; range(from,to);
        var result=mapper.createObjectNode();
        result.put("timezone",time.zone(shop).getId()); result.put("fromDate",from.toString()); result.put("toDate",to.toString());
        result.set("totals",store.rows("""
            select currency,
                coalesce(sum(grand_total) filter(where purchase_date=?),0) as today_purchase_total,
                count(*) filter(where purchase_date=?) as today_purchase_count,
                coalesce(sum(grand_total) filter(where purchase_date between ? and ?),0) as month_purchase_total,
                count(*) filter(where purchase_date between ? and ?) as month_purchase_count,
                coalesce(sum(grand_total) filter(where purchase_date between ? and ?),0) as period_purchase_total,
                coalesce(sum(outstanding_amount),0) as outstanding_amount
            from purchases where shop_id=? and status in ('CONFIRMED','PARTIALLY_RETURNED','RETURNED') group by currency
            """,today,today,month,today,month,today,from,to,shop).stream().collect(
                java.util.stream.Collector.of(mapper::createArrayNode,(a,n)->a.add(n),(a,b)->a.addAll(b))));
        result.set("cashPaid",mapper.valueToTree(store.rows("""
            select p.currency,coalesce(sum(pay.amount),0) as paid_amount from purchase_payments pay
            join purchases p on p.id=pay.purchase_id and p.shop_id=pay.shop_id
            where pay.shop_id=? and pay.payment_date between ? and ? group by p.currency
            """,shop,from,to)));
        result.put("activeSupplierCount",db.queryForObject("select count(*) from suppliers where shop_id=? and status='ACTIVE'",Long.class,shop));
        String currency=com.binhlaig.pos.shop.RegionCurrency.forRegion(actor.shop().getRegion()).code();
        // Scalar dashboard values are in the current shop currency. Never add currencies.
        result.put("currency",currency);
        for(String field:List.of("todayPurchaseTotal","monthPurchaseTotal","outstandingAmount")) {
            BigDecimal value=BigDecimal.ZERO;
            for(JsonNode total:result.path("totals"))
                if(currency.equals(total.path("currency").asText())) value=total.path(field).decimalValue();
            result.put(field,value);
        }
        BigDecimal paid=BigDecimal.ZERO;
        for(JsonNode payment:result.path("cashPaid"))
            if(currency.equals(payment.path("currency").asText())) paid=payment.path("paidAmount").decimalValue();
        result.put("paidAmount",paid);
        if(result.path("totals").isEmpty()) {
            var zero=mapper.createObjectNode(); zero.put("currency",currency);
            for(String field:List.of("todayPurchaseTotal","todayPurchaseCount","monthPurchaseTotal","monthPurchaseCount","periodPurchaseTotal","outstandingAmount")) zero.put(field,0);
            ((com.fasterxml.jackson.databind.node.ArrayNode)result.path("totals")).add(zero);
        }
        result.set("lastSevenDays",mapper.valueToTree(store.rows("""
            with currencies as (select ?::varchar as currency union select currency from purchases where shop_id=? and status in ('CONFIRMED','PARTIALLY_RETURNED','RETURNED'))
            select d.day::date as date,c.currency,coalesce(sum(p.grand_total),0) as total,
                coalesce(sum(p.grand_total),0) as purchase_total,count(p.id) as purchase_count
            from generate_series(?::date,?::date,interval '1 day') d(day) cross join currencies c
            left join purchases p on p.shop_id=? and p.status in ('CONFIRMED','PARTIALLY_RETURNED','RETURNED') and p.purchase_date=d.day::date and p.currency=c.currency
            group by d.day,c.currency order by d.day,c.currency
            """,currency,shop,today.minusDays(6),today,shop)));
        result.set("recentPurchases",mapper.valueToTree(store.rows("select * from purchases where shop_id=? and status in ('CONFIRMED','PARTIALLY_RETURNED','RETURNED') order by purchase_date desc,id desc limit 10",shop)));
        result.set("topProducts",mapper.valueToTree(store.rows("""
            select i.product_id,i.stock_unit,p.currency,sum(i.stock_quantity) as stock_quantity,sum(i.landed_cost) as landed_cost
            from purchase_items i join purchases p on p.id=i.purchase_id and p.shop_id=i.shop_id
            where p.shop_id=? and p.status in ('CONFIRMED','PARTIALLY_RETURNED','RETURNED') and p.purchase_date between ? and ?
            group by i.product_id,i.stock_unit,p.currency order by sum(i.landed_cost) desc limit 10
            """,shop,from,to)));
        result.set("outstandingSuppliers",mapper.valueToTree(outstanding(shop)));
        result.put("returnedPurchaseValue",db.queryForObject("""
            select coalesce(sum(r.supplier_credit_amount),0) from purchase_returns r join purchases p on p.shop_id=r.shop_id and p.id=r.purchase_id
            where r.shop_id=? and p.currency=? and r.return_date between ? and ?
            """,BigDecimal.class,shop,currency,from,to));
        result.put("supplierRefunds",db.queryForObject("""
            select coalesce(sum(r.amount),0) from purchase_refunds r join purchases p on p.shop_id=r.shop_id and p.id=r.purchase_id
            where r.shop_id=? and p.currency=? and r.refund_date between ? and ?
            """,BigDecimal.class,shop,currency,from,to));
        result.put("returnsEnabled",true);
        return result;
    }
}
