package com.binhlaig.pos.factory.finance;

import com.binhlaig.pos.admin.ShopRepository;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.UserRepository;
import com.binhlaig.pos.factory.receiving.ReceivingBulkSupport;
import com.fasterxml.jackson.databind.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor @Transactional
public class FinanceService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final UserRepository users;
    private final ShopRepository shops;
    static final BigDecimal RATE=new BigDecimal("0.15");
    static final String FORMULA="(income + expense) * rate";
    public record Close(LocalDate date,String previewToken) {}
    public record Source(String sourceType,String sourceId,LocalDate date,String currency,String amount) {}
    public record Issue(String sourceType,String sourceId,String reason) {}
    public record Total(String currency,String income,String expense,String estimatedProfit) {}
    public record Preview(LocalDate date,String timezone,String formula,String rate,String previewToken,
                          boolean canClose,boolean emptyDay,String label,List<Total> totals,List<Source> sources,List<Issue> issues) {}
    public static class Conflict extends RuntimeException {
        public final String code; public final Object details;
        Conflict(String code,Object details){super(code);this.code=code;this.details=details;}
    }
    private AccountPrincipal owner(Authentication a) {
        var p=AccountPrincipal.require(a);
        if(p.requireUser(users).getRole()!=Role.ADMIN || a.getAuthorities().stream().noneMatch(x->x.getAuthority().equals("ROLE_ADMIN"))
                || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->new ResponseStatusException(HttpStatus.FORBIDDEN)).getBusinessType()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Factory owner required");
        return p;
    }
    private String zone(long shop){return com.binhlaig.pos.common.ShopTime.validate(shops.findById(shop).orElseThrow().getTimezone());}
    private void date(LocalDate date,String zone){
        if(date==null || date.getYear()<1900 || date.getYear()>9999)throw new IllegalArgumentException("Invalid accounting date");
        if(date.isAfter(LocalDate.now(ZoneId.of(zone))))throw new IllegalArgumentException("Future accounting date is not allowed");
    }
    private JsonNode tree(String value){try{return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value);}catch(Exception e){throw new IllegalStateException(e);}}
    private static String plain(BigDecimal value){return value.stripTrailingZeros().toPlainString();}
    private static BigDecimal amount(String value,String field){
        try {var n=new BigDecimal(value);if(n.signum()<0 || n.precision()>60 || Math.abs(n.scale())>64)throw new IllegalArgumentException();return n;}
        catch(Exception e){throw new IllegalArgumentException("Missing or invalid "+field);}
    }
    private static String currency(String value){
        if(value==null || !value.matches("[A-Z]{3}"))throw new IllegalArgumentException("Missing or invalid currency");return value;
    }
    // One SQL statement gives preview a single PostgreSQL statement snapshot across both ledgers.
    private List<Map<String,Object>> candidates(long shop,LocalDate date){
        return db.queryForList("""
            select 'ORDER' as type,o.id::text as id,o.document->>'deliveryDate' as date,
                   o.document->>'currency' as currency,o.document->>'total' as amount,null::text as count,null::text as bulk,
                   exists(select 1 from factory_finance_sources s where s.shop_id=o.shop_id and s.source_type='ORDER' and s.source_id=o.id::text) as used
            from factory_orders o where o.shop_id=? and o.status='CONFIRMED' and o.deleted_at is null
              and (o.document->>'deliveryDate'=? or coalesce(o.document->>'deliveryDate','') !~ '^\\d{4}-\\d{2}-\\d{2}$')
            union all
            select 'RECEIVING',r.id::text,r.received_date::text,r.currency,null,d.package_count::text,(r.snapshot->'bulk')::text,
                   exists(select 1 from factory_finance_sources s where s.shop_id=r.shop_id and s.source_type='RECEIVING' and s.source_id=r.id::text)
            from factory_receivings r left join factory_bulk_receipt_details d on d.shop_id=r.shop_id and d.receiving_id=r.id
            where r.shop_id=? and r.status='CONFIRMED' and r.stock_kind='BULK' and r.received_date=?
            order by type,id
            """,shop,date.toString(),shop,date);
    }
    private Preview calculate(long shop,LocalDate date,String zone){
        var sources=new ArrayList<Source>();var issues=new ArrayList<Issue>();var sums=new TreeMap<String,BigDecimal[]>();
        for(var row:candidates(shop,date)){
            String type=(String)row.get("type"),id=(String)row.get("id");
            try {
                LocalDate sourceDate;
                try{sourceDate=LocalDate.parse((String)row.get("date"));}catch(Exception e){throw new IllegalArgumentException("Missing or invalid source date");}
                String money=currency((String)row.get("currency"));BigDecimal value;
                if(type.equals("ORDER"))value=amount((String)row.get("amount"),"order total");
                else {
                    var count=ReceivingBulkSupport.count(amount((String)row.get("count"),"package count"));
                    var bulk=tree(Objects.toString(row.get("bulk"),"{}"));
                    amount(bulk.path("purchaseCostPerPackage").asText(),"purchase cost per package");
                    value=ReceivingBulkSupport.total(count,bulk,"purchaseCostPerPackage");
                }
                sources.add(new Source(type,id,sourceDate,money,plain(value)));
                if(Boolean.TRUE.equals(row.get("used")))issues.add(new Issue(type,id,"SOURCE_ALREADY_CLOSED"));
                var sum=sums.computeIfAbsent(money,k->new BigDecimal[]{BigDecimal.ZERO,BigDecimal.ZERO});
                int index=type.equals("ORDER")?0:1;sum[index]=sum[index].add(value);
            }catch(IllegalArgumentException e){issues.add(new Issue(type,id,e.getMessage()));}
        }
        var totals=sums.entrySet().stream().map(e->new Total(e.getKey(),plain(e.getValue()[0]),plain(e.getValue()[1]),plain(e.getValue()[0].add(e.getValue()[1]).multiply(RATE)))).toList();
        String token;
        try{token=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsString(List.of(shop,date.toString(),zone,FORMULA,plain(RATE),sources,issues)).getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
        boolean empty=sources.isEmpty()&&issues.isEmpty();
        return new Preview(date,zone,FORMULA,plain(RATE),token,issues.isEmpty(),empty,empty?"စာရင်းမရှိ":"နေ့စာရင်း",totals,List.copyOf(sources),List.copyOf(issues));
    }
    public Preview preview(Authentication auth,LocalDate date){var p=owner(auth);String zone=zone(p.shopId());date(date,zone);return calculate(p.shopId(),date,zone);}
    public Object close(Authentication auth,Close request){
        var p=owner(auth);String zone=zone(p.shopId());
        if(request==null || request.previewToken()==null || !request.previewToken().matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Preview token required");
        date(request.date(),zone);
        // Same lock as PackingService / ReceivingService / DispatchService, held through commit.
        db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,p.shopId());
        var existing=db.queryForList("select id,preview_token from factory_finance_closes where shop_id=? and period_type='DAY' and period_start=?",p.shopId(),request.date());
        if(!existing.isEmpty()){
            var row=existing.getFirst();
            if(!request.previewToken().equals(row.get("preview_token")))throw new Conflict("DAY_ALREADY_CLOSED",Map.of("id",row.get("id")));
            return detailFor(p.shopId(),(UUID)row.get("id"));
        }
        var preview=calculate(p.shopId(),request.date(),zone);
        if(!preview.previewToken().equals(request.previewToken()))throw new Conflict("STALE_PREVIEW",Map.of("message","Reload daily preview"));
        if(!preview.canClose())throw new Conflict("INCOMPLETE_SOURCES",preview.issues());
        UUID id=UUID.randomUUID();
        db.update("insert into factory_finance_closes(id,shop_id,period_type,period_start,timezone,closed_by,formula,rate,preview_token,empty_day) values(?,?,'DAY',?,?,?,?,?,?,?)",id,p.shopId(),request.date(),zone,p.accountId(),FORMULA,RATE,request.previewToken(),preview.emptyDay());
        for(var t:preview.totals())db.update("insert into factory_finance_totals(shop_id,close_id,currency,income,expense,estimated_profit) values(?,?,?,?,?,?)",p.shopId(),id,t.currency(),new BigDecimal(t.income()),new BigDecimal(t.expense()),new BigDecimal(t.estimatedProfit()));
        for(var s:preview.sources())db.update("insert into factory_finance_sources(shop_id,close_id,source_type,source_id,source_date,currency,amount) values(?,?,?,?,?,?,?)",p.shopId(),id,s.sourceType(),s.sourceId(),s.date(),s.currency(),new BigDecimal(s.amount()));
        return detailFor(p.shopId(),id);
    }
    private Map<String,Object> summary(Map<String,Object> row){
        return Map.of("id",row.get("id"),"date",row.get("period_start").toString(),"periodType","DAY","timezone",row.get("timezone"),"closedBy",row.get("closed_by"),"closedAt",((java.sql.Timestamp)row.get("closed_at")).toInstant().toString(),"formula",row.get("formula"),"rate",plain((BigDecimal)row.get("rate")),"emptyDay",row.get("empty_day"),"label",Boolean.TRUE.equals(row.get("empty_day"))?"စာရင်းမရှိ":"နေ့စာရင်း");
    }
    private Object detailFor(long shop,UUID id){
        var rows=db.queryForList("select * from factory_finance_closes where shop_id=? and id=?",shop,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Finance close not found");
        var result=new LinkedHashMap<String,Object>(summary(rows.getFirst()));
        result.put("totals",db.query("select * from factory_finance_totals where shop_id=? and close_id=? order by currency",(r,n)->new Total(r.getString("currency"),plain(r.getBigDecimal("income")),plain(r.getBigDecimal("expense")),plain(r.getBigDecimal("estimated_profit"))),shop,id));
        var sources=db.query("select * from factory_finance_sources where shop_id=? and close_id=? order by source_type,source_id",(r,n)->new Source(r.getString("source_type"),r.getString("source_id"),r.getDate("source_date").toLocalDate(),r.getString("currency"),plain(r.getBigDecimal("amount"))),shop,id);
        result.put("sources",sources);
        var included=new HashSet<String>();sources.forEach(s->included.add(s.sourceType()+":"+s.sourceId()));
        var late=candidates(shop,((java.sql.Date)rows.getFirst().get("period_start")).toLocalDate()).stream()
                .filter(r->!included.contains(r.get("type")+":"+r.get("id")))
                .map(r->Map.of("sourceType",r.get("type"),"sourceId",r.get("id"))).toList();
        result.put("lateSources",late);return result;
    }
    public Object detail(Authentication auth,UUID id){return detailFor(owner(auth).shopId(),id);}
    public Object list(Authentication auth,int page,int size){
        long shop=owner(auth).shopId();if(page<0||size<1||size>100)throw new IllegalArgumentException("Invalid pagination");
        return Map.of("content",db.queryForList("select * from factory_finance_closes where shop_id=? order by period_start desc,id limit ? offset ?",shop,size,(long)page*size).stream().map(this::summary).toList(),"page",page,"size",size,"totalElements",db.queryForObject("select count(*) from factory_finance_closes where shop_id=?",Long.class,shop));
    }
}
