package com.binhlaig.pos.modules.purchase;

import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.common.ShopTime;
import com.binhlaig.pos.modules.product.*;
import com.binhlaig.pos.modules.supplier.SupplierService;
import com.binhlaig.pos.shop.RegionCurrency;
import com.fasterxml.jackson.databind.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Supplier;
import static com.binhlaig.pos.modules.purchase.PurchaseDtos.*;
import static com.binhlaig.pos.modules.purchase.PurchaseCalculation.*;
import static com.binhlaig.pos.modules.purchase.PurchaseException.*;

@Service @RequiredArgsConstructor @Transactional
public class PurchaseService {
    private final JdbcTemplate db;
    private final PurchaseStore store;
    private final AccountContextService accounts;
    private final ShopTime time;
    private final ProductRepository products;
    private final StockService stock;
    private final StockRequestService requests;
    private final SupplierService suppliers;
    private final com.binhlaig.pos.factory.stock.FactoryStockService factory;

    private AccountContextService.Context owner(Authentication auth) {
        var actor=accounts.requireOwner(auth);
        if(!Set.of("SUPERMARKET","MINI_SHOP").contains(String.valueOf(actor.shop().getBusinessType())))
            throw new PurchaseException(HttpStatus.FORBIDDEN,"PURCHASE_PERMISSION_DENIED","Shop purchase management requires a mini shop or supermarket");
        return actor;
    }
    private JsonNode retry(long shop,String operation,String requestId,Object payload,Supplier<JsonNode> action) {
        uuid(requestId);
        try {
            return requests.execute(shop,"PUR_"+operation+"_"+requestId,"PURCHASE_"+operation,payload,JsonNode.class,action);
        } catch(org.springframework.web.server.ResponseStatusException ex) {
            if(ex.getStatusCode().value()==409 && !(ex instanceof PurchaseException))
                throw conflict("IDEMPOTENCY_CONFLICT","requestId was already used with a different payload or target");
            throw ex;
        }
    }
    private static UUID uuid(String value) {
        try {
            UUID id=UUID.fromString(value);
            if(!id.toString().equals(value)) throw new IllegalArgumentException();
            return id;
        } catch(RuntimeException e) { throw invalid("PURCHASE_INVALID_REQUEST_ID","Canonical UUID requestId required"); }
    }
    private static void version(JsonNode p,Long expected) {
        if(expected==null || p.path("version").asLong()!=expected)
            throw conflict("PURCHASE_VERSION_CONFLICT","Purchase changed; reload before retrying");
    }
    private static void draft(JsonNode p) {
        if(!"DRAFT".equals(p.path("status").asText())) throw conflict("PURCHASE_NOT_EDITABLE","Only drafts may be edited or confirmed");
    }
    private Product product(long shop,long id) {
        var p=products.findByIdAndShopIdForUpdate(id,shop)
                .orElseThrow(()->new PurchaseException(HttpStatus.NOT_FOUND,"PRODUCT_NOT_FOUND","Product not found in this shop"));
        if(p.getDeletedAt()!=null) throw conflict("PRODUCT_NOT_FOUND","Product has been deleted");
        if(factory.mapped(p)) throw conflict("PURCHASE_INVALID_PRODUCT","Factory inventory must use the warehouse receiving workflow");
        return p;
    }
    private LocalDate date(long shop,LocalDate proposed) {
        LocalDate today=time.workDate(shop,Instant.now());
        LocalDate d=proposed==null ? today : proposed;
        if(d.getYear()<1900 || d.getYear()>9999 || d.isAfter(today)) throw invalid("PURCHASE_INVALID_DATE","Date must be between 1900 and today in the shop timezone");
        return d;
    }
    public JsonNode create(Authentication auth,Save r) {
        var actor=owner(auth); long shop=actor.getShopId();
        return retry(shop,"CREATE",r.requestId(),r,()->save(actor,null,r));
    }
    public JsonNode update(Authentication auth,long id,Save r) {
        var actor=owner(auth);
        return retry(actor.getShopId(),"UPDATE",r.requestId(),Map.of("id",id,"body",r),()->save(actor,id,r));
    }
    private record Line(Product product,Item input,BigDecimal factor,BigDecimal quantity,BigDecimal cost,BigDecimal subtotal) {}
    private JsonNode save(AccountContextService.Context actor,Long id,Save r) {
        long shop=actor.getShopId();
        if(id!=null) { var old=store.purchase(shop,id,true); draft(old); version(old,r.version()); }
        if(r.items()==null || r.items().isEmpty() || r.items().size()>200) throw invalid("INVALID_PURCHASE_QUANTITY","1..200 items required");
        LocalDate purchaseDate=date(shop,r.purchaseDate());
        String supplierName=r.supplierNameSnapshot();
        if(r.supplierId()!=null) {
            var s=suppliers.get(shop,r.supplierId());
            if(!"ACTIVE".equals(s.path("status").asText())) throw conflict("SUPPLIER_INACTIVE","Select an active supplier");
            supplierName=s.path("name").asText();
        }
        var lines=new ArrayList<Line>();
        requests.lockProducts(shop,r.items().stream().map(Item::productId).toList());
        for(Item input:r.items()) {
            Product p=product(shop,input.productId());
            String purchaseUnit=unit(input.purchaseUnit());
            var configured=db.queryForList("select factor from purchase_unit_conversions where shop_id=? and product_id=? and purchase_unit=? and stock_unit=?",
                    shop,p.getId(),purchaseUnit,unit(p.getUnit()));
            BigDecimal factor=PurchaseCalculation.conversion(p.getUnit(),purchaseUnit,configured.isEmpty() ? null : (BigDecimal)configured.getFirst().get("factor"));
            BigDecimal received=stockQuantity(input.quantity(),factor,p.getUnit());
            BigDecimal unitCost,subtotal;
            if(input.calculationMode()==CalculationMode.UNIT_COST) {
                if(input.totalPrice()!=null) throw invalid("INVALID_PURCHASE_COST","UNIT_COST does not accept totalPrice");
                unitCost=cost(input.unitCost()); subtotal=money(round(input.quantity().multiply(unitCost)));
            } else if(input.calculationMode()==CalculationMode.TOTAL_PRICE) {
                if(input.unitCost()!=null) throw invalid("INVALID_PURCHASE_COST","TOTAL_PRICE does not accept unitCost");
                subtotal=money(input.totalPrice()); unitCost=cost(subtotal.divide(input.quantity(),8,RoundingMode.HALF_UP));
            } else throw invalid("INVALID_PURCHASE_COST","Explicit calculationMode required");
            lines.add(new Line(p,input,factor,received,unitCost,subtotal));
        }
        var values=lines.stream().map(Line::subtotal).toList();
        BigDecimal subtotal=money(values.stream().reduce(BigDecimal.ZERO,BigDecimal::add));
        BigDecimal discount=optionalMoney(r.discountAmount()), transport=optionalMoney(r.transportCost()), other=optionalMoney(r.otherCost());
        if(discount.compareTo(subtotal)>0) throw invalid("INVALID_PURCHASE_COST","Discount exceeds subtotal");
        BigDecimal total=money(subtotal.subtract(discount).add(transport).add(other));
        expected(r.expectedGrandTotal(),total);
        String paymentStatus=total.signum()==0 ? "PAID" : "UNPAID";
        if(id==null) {
            long sequence=db.queryForObject("""
                insert into purchase_number_sequences(shop_id,purchase_date,last_number) values(?,?,1)
                on conflict(shop_id,purchase_date) do update set last_number=purchase_number_sequences.last_number+1 returning last_number
                """,Long.class,shop,purchaseDate);
            String number="PUR-"+purchaseDate.format(DateTimeFormatter.BASIC_ISO_DATE)+"-"+String.format(Locale.ROOT,"%04d",sequence);
            id=db.queryForObject("""
                insert into purchases(shop_id,supplier_id,supplier_name_snapshot,purchase_no,invoice_no,purchase_date,currency,
                    subtotal,discount_amount,transport_cost,other_cost,grand_total,outstanding_amount,status,payment_status,note,request_id,created_by)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,'DRAFT',?,?,?,?) returning id
                """,Long.class,shop,r.supplierId(),supplierName,number,r.invoiceNo(),purchaseDate,
                    RegionCurrency.forRegion(actor.shop().getRegion()).code(),subtotal,discount,transport,other,total,total,
                    paymentStatus,r.note(),uuid(r.requestId()),actor.getUserId());
        } else {
            db.update("""
                update purchases set supplier_id=?,supplier_name_snapshot=?,invoice_no=?,purchase_date=?,subtotal=?,discount_amount=?,
                transport_cost=?,other_cost=?,grand_total=?,outstanding_amount=?,payment_status=?,note=?,version=version+1,updated_at=now()
                where shop_id=? and id=?
                """,r.supplierId(),supplierName,r.invoiceNo(),purchaseDate,subtotal,discount,transport,other,total,total,paymentStatus,r.note(),shop,id);
            db.update("delete from purchase_items where shop_id=? and purchase_id=?",shop,id);
        }
        var discounts=allocate(discount,values); var transports=allocate(transport,values); var others=allocate(other,values);
        for(int i=0;i<lines.size();i++) {
            var l=lines.get(i); var p=l.product();
            BigDecimal landed=money(l.subtotal().subtract(discounts.get(i)).add(transports.get(i)).add(others.get(i)));
            BigDecimal landedUnit=cost(landed.divide(l.quantity(),8,RoundingMode.HALF_UP));
            db.update("""
                insert into purchase_items(shop_id,purchase_id,product_id,line_number,product_name_snapshot,sku_snapshot,barcode_snapshot,
                    stock_unit,purchase_unit,purchase_quantity,stock_quantity,conversion_factor,calculation_mode,unit_cost,line_subtotal,
                    allocated_discount,allocated_transport_cost,allocated_other_cost,landed_cost,landed_unit_cost)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,shop,id,p.getId(),i,p.getProductName(),p.getSku(),p.getBarcode(),p.getUnit(),unit(l.input().purchaseUnit()),l.input().quantity(),
                    l.quantity(),l.factor(),l.input().calculationMode().name(),l.cost(),l.subtotal(),discounts.get(i),transports.get(i),others.get(i),landed,landedUnit);
        }
        return store.detail(shop,id);
    }
    static void expected(BigDecimal expected,BigDecimal total) {
        if(money(expected).compareTo(total)!=0) throw invalid("PURCHASE_TOTAL_MISMATCH","Expected total differs from server total");
    }
    public JsonNode confirm(Authentication auth,long id,Confirm r) {
        var actor=owner(auth); long shop=actor.getShopId();
        return retry(shop,"CONFIRM",r.requestId(),Map.of("id",id,"body",r),()->{
            var purchase=store.purchase(shop,id,true); draft(purchase); version(purchase,r.version());
            expected(r.expectedGrandTotal(),purchase.path("grandTotal").decimalValue());
            var items=store.rows("select * from purchase_items where shop_id=? and purchase_id=? order by line_number",shop,id);
            if(items.isEmpty()) throw invalid("INVALID_PURCHASE_QUANTITY","Items required");
            requests.lockProducts(shop,items.stream().map(i->i.path("productId").asLong()).toList());
            // Repeated product lines are received as one quantity/value to avoid order-dependent cost rounding.
            var quantities=new TreeMap<Long,BigDecimal>(); var costs=new TreeMap<Long,BigDecimal>();
            for(var item:items) {
                long productId=item.path("productId").asLong(); Product p=product(shop,productId);
                if(!unit(p.getUnit()).equals(unit(item.path("stockUnit").asText())))
                    throw conflict("INVALID_PURCHASE_UNIT","Product unit changed; edit the draft before confirmation");
                quantities.merge(productId,item.path("stockQuantity").decimalValue(),BigDecimal::add);
                costs.merge(productId,item.path("landedCost").decimalValue(),BigDecimal::add);
            }
            for(long productId:quantities.keySet()) {
                Product p=product(shop,productId); BigDecimal q=inventoryQuantity(quantities.get(productId));
                BigDecimal avg=average(p.getProductQuantityAmount(),p.getAverageInventoryCost(),q,costs.get(productId));
                stock.receivePurchase(p,q,costs.get(productId).divide(q,8,RoundingMode.HALF_UP),shop,id,actor.getUserId(),uuid(r.requestId()));
                p.setAverageInventoryCost(avg);
            }
            products.flush();
            db.update("update purchases set status='CONFIRMED',confirmed_by=?,confirmed_at=now(),updated_at=now(),version=version+1 where shop_id=? and id=?",actor.getUserId(),shop,id);
            if(r.initialPayment()!=null) {
                var pay=r.initialPayment();
                recordPayment(actor,id,new Payment(r.requestId(),pay.paymentMethod(),pay.amount(),null,pay.paymentReference(),pay.note()),"CONFIRM");
            }
            return store.detail(shop,id);
        });
    }
    public JsonNode payment(Authentication auth,long id,Payment r) {
        var actor=owner(auth);
        return retry(actor.getShopId(),"PAYMENT",r.requestId(),Map.of("id",id,"body",r),()->{
            recordPayment(actor,id,r,"PAYMENT"); return store.detail(actor.getShopId(),id);
        });
    }
    private void recordPayment(AccountContextService.Context actor,long id,Payment r,String operation) {
        long shop=actor.getShopId(); var p=store.purchase(shop,id,true);
        if(!Set.of("CONFIRMED","PARTIALLY_RETURNED","RETURNED").contains(p.path("status").asText())) throw conflict("PURCHASE_INVALID_STATUS","Payments require confirmed goods receipt");
        BigDecimal amount=money(r.amount());
        if(amount.signum()==0 || r.paymentMethod()==null) throw invalid("INVALID_PURCHASE_COST","Positive payment and payment method required");
        BigDecimal paid=db.queryForObject("select coalesce(sum(amount),0) from purchase_payments where shop_id=? and purchase_id=?",BigDecimal.class,shop,id);
        if(amount.compareTo(p.path("outstandingAmount").decimalValue())>0) throw conflict("PURCHASE_PAYMENT_EXCEEDS_BALANCE","Payment exceeds outstanding balance");
        LocalDate paymentDate=date(shop,r.paymentDate());
        if(paymentDate.isBefore(LocalDate.parse(p.path("purchaseDate").asText()))) throw invalid("PURCHASE_INVALID_DATE","Payment cannot predate purchase");
        db.update("""
            insert into purchase_payments(shop_id,purchase_id,amount,payment_method,payment_reference,payment_date,note,request_id,created_by,operation)
            values(?,?,?,?,?,?,?,?,?,?)
            """,shop,id,amount,r.paymentMethod().name(),r.paymentReference(),paymentDate,r.note(),uuid(r.requestId()),actor.getUserId(),operation);
        balances(shop,id,p.path("returnedAmount").decimalValue(),paid.add(amount),p.path("refundedAmount").decimalValue());
    }
    private void balances(long shop,long id,BigDecimal returned,BigDecimal paid,BigDecimal refunded) {
        var p=store.purchase(shop,id,false);
        BigDecimal netTotal=p.path("grandTotal").decimalValue().subtract(returned), netPaid=paid.subtract(refunded);
        BigDecimal outstanding=netTotal.subtract(netPaid).max(BigDecimal.ZERO);
        String status=outstanding.signum()==0 ? "PAID" : netPaid.signum()==0 ? "UNPAID" : "PARTIAL";
        db.update("""
            update purchases set returned_amount=?,paid_amount=?,refunded_amount=?,outstanding_amount=?,payment_status=?,
                version=version+1,updated_at=now() where shop_id=? and id=?
            """,returned,paid,refunded,outstanding,status,shop,id);
    }
    public JsonNode returnGoods(Authentication auth,long id,ReturnGoods r) {
        var actor=owner(auth);
        return retry(actor.getShopId(),"RETURN",r.requestId(),Map.of("id",id,"body",r),()->returnGoods(actor,id,r,false));
    }
    public JsonNode reverse(Authentication auth,long id,Reverse r) {
        var actor=owner(auth); long shop=actor.getShopId();
        return retry(shop,"REVERSE",r.requestId(),Map.of("id",id,"body",r),()->{
            var p=store.purchase(shop,id,true);
            if(!"CONFIRMED".equals(p.path("status").asText())
                    || db.queryForObject("select count(*) from purchase_returns where shop_id=? and purchase_id=?",Long.class,shop,id)>0)
                throw conflict("PURCHASE_INVALID_STATUS","Full reversal requires a confirmed purchase without previous returns");
            expected(r.expectedCreditAmount(),p.path("grandTotal").decimalValue());
            var items=store.rows("select id,stock_quantity from purchase_items where shop_id=? and purchase_id=? order by id",shop,id)
                    .stream().map(i->new ReturnItem(i.path("id").asLong(),i.path("stockQuantity").decimalValue())).toList();
            return returnGoods(actor,id,new ReturnGoods(r.requestId(),r.version(),r.reason(),r.returnDate(),r.expectedCreditAmount(),items),true);
        });
    }
    private record ReturnedLine(JsonNode source,BigDecimal quantity,BigDecimal purchaseValue,BigDecimal inventoryUnitCost,BigDecimal inventoryValue) {}
    private JsonNode returnGoods(AccountContextService.Context actor,long id,ReturnGoods r,boolean reversal) {
        long shop=actor.getShopId(); var p=store.purchase(shop,id,true); version(p,r.version());
        if(!Set.of("CONFIRMED","PARTIALLY_RETURNED").contains(p.path("status").asText()))
            throw conflict("PURCHASE_INVALID_STATUS","Only received purchases with remaining items can be returned");
        if(r.reason()==null || r.reason().isBlank() || r.reason().length()>500 || r.items()==null || r.items().isEmpty() || r.items().size()>200)
            throw invalid("INVALID_PURCHASE_RETURN","Reason and 1..200 return items required");
        LocalDate returnedOn=date(shop,r.returnDate());
        if(returnedOn.isBefore(LocalDate.parse(p.path("purchaseDate").asText())))
            throw invalid("PURCHASE_INVALID_DATE","Return cannot predate purchase");
        BigDecimal credit=money(r.supplierCreditAmount());
        var sources=new HashMap<Long,JsonNode>();
        store.rows("select * from purchase_items where shop_id=? and purchase_id=?",shop,id).forEach(i->sources.put(i.path("id").asLong(),i));
        var requested=new TreeMap<Long,BigDecimal>();
        for(var item:r.items()) {
            if(item==null || item.purchaseItemId()==null || !sources.containsKey(item.purchaseItemId())
                    || requested.putIfAbsent(item.purchaseItemId(),inventoryQuantity(item.stockQuantity()))!=null)
                throw invalid("INVALID_PURCHASE_RETURN","Return items must be distinct lines of this purchase");
        }
        requests.lockProducts(shop,requested.keySet().stream().map(line->sources.get(line).path("productId").asLong()).toList());
        var lines=new ArrayList<ReturnedLine>(); var quantities=new TreeMap<Long,BigDecimal>();
        BigDecimal purchaseValue=BigDecimal.ZERO, inventoryValue=BigDecimal.ZERO;
        for(var entry:requested.entrySet()) {
            var source=sources.get(entry.getKey()); long productId=source.path("productId").asLong(); Product product=product(shop,productId);
            if(!unit(product.getUnit()).equals(unit(source.path("stockUnit").asText())))
                throw conflict("INVALID_PURCHASE_UNIT","Cannot return after changing the stock unit");
            BigDecimal q=stockQuantity(entry.getValue(),BigDecimal.ONE,product.getUnit());
            var previous=store.rows("select coalesce(sum(stock_quantity),0) as quantity,coalesce(sum(purchase_value),0) as value from purchase_return_items where shop_id=? and purchase_item_id=?",shop,entry.getKey()).getFirst();
            BigDecimal cumulative=previous.path("quantity").decimalValue().add(q), original=source.path("stockQuantity").decimalValue();
            if(cumulative.compareTo(original)>0) throw conflict("PURCHASE_RETURN_EXCEEDS_QUANTITY","Return exceeds unreturned receipt quantity");
            if(product.getAverageInventoryCost()==null) throw conflict("INVENTORY_COST_UNKNOWN","Reviewed inventory cost required before return");
            BigDecimal lineValue=source.path("landedCost").decimalValue().multiply(cumulative).divide(original,2,RoundingMode.HALF_UP)
                    .subtract(previous.path("value").decimalValue());
            BigDecimal inventory=product.getAverageInventoryCost().multiply(q).setScale(8,RoundingMode.HALF_UP);
            lines.add(new ReturnedLine(source,q,lineValue,product.getAverageInventoryCost(),inventory));
            quantities.merge(productId,q,BigDecimal::add); purchaseValue=purchaseValue.add(lineValue); inventoryValue=inventoryValue.add(inventory);
        }
        if(credit.compareTo(purchaseValue)>0 || credit.add(p.path("returnedAmount").decimalValue()).compareTo(p.path("grandTotal").decimalValue())>0)
            throw conflict("PURCHASE_RETURN_EXCEEDS_VALUE","Agreed supplier credit cannot exceed returned landed value");
        for(var entry:quantities.entrySet())
            if(product(shop,entry.getKey()).getProductQuantityAmount().compareTo(entry.getValue())<0)
                throw conflict("PURCHASE_RETURN_INSUFFICIENT_STOCK","Not enough stock to return; sold or repacked stock cannot be invented");
        long returnId=db.queryForObject("""
            insert into purchase_returns(shop_id,purchase_id,kind,return_date,reason,supplier_credit_amount,purchase_value,inventory_value,request_id,created_by)
            values(?,?,?,?,?,?,?,?,?,?) returning id
            """,Long.class,shop,id,reversal ? "REVERSAL" : "RETURN",returnedOn,r.reason(),credit,purchaseValue,inventoryValue,uuid(r.requestId()),actor.getUserId());
        for(var line:lines) db.update("""
            insert into purchase_return_items(shop_id,purchase_id,return_id,purchase_item_id,product_id,stock_unit,stock_quantity,purchase_value,inventory_unit_cost,inventory_value)
            values(?,?,?,?,?,?,?,?,?,?)
            """,shop,id,returnId,line.source().path("id").asLong(),line.source().path("productId").asLong(),line.source().path("stockUnit").asText(),
                line.quantity(),line.purchaseValue(),line.inventoryUnitCost(),line.inventoryValue());
        for(var entry:quantities.entrySet()) stock.returnPurchase(product(shop,entry.getKey()),entry.getValue(),shop,id,returnId,actor.getUserId(),uuid(r.requestId()),r.reason());
        products.flush();
        balances(shop,id,p.path("returnedAmount").decimalValue().add(credit),p.path("paidAmount").decimalValue(),p.path("refundedAmount").decimalValue());
        boolean full=db.queryForObject("""
            select not exists(select 1 from purchase_items i where i.shop_id=? and i.purchase_id=? and i.stock_quantity>
                (select coalesce(sum(r.stock_quantity),0) from purchase_return_items r where r.shop_id=i.shop_id and r.purchase_item_id=i.id))
            """,Boolean.class,shop,id);
        db.update("update purchases set status=? where shop_id=? and id=?",full ? "RETURNED" : "PARTIALLY_RETURNED",shop,id);
        return store.detail(shop,id);
    }
    public JsonNode refund(Authentication auth,long id,Refund r) {
        var actor=owner(auth); long shop=actor.getShopId();
        return retry(shop,"REFUND",r.requestId(),Map.of("id",id,"body",r),()->{
            var p=store.purchase(shop,id,true); BigDecimal amount=money(r.amount());
            if(amount.signum()==0 || r.paymentMethod()==null || r.reason()==null || r.reason().isBlank() || r.reason().length()>500)
                throw invalid("INVALID_PURCHASE_RETURN","Positive refund, payment method and reason required");
            if(amount.compareTo(p.path("refundDueAmount").decimalValue())>0)
                throw conflict("PURCHASE_REFUND_EXCEEDS_BALANCE","Refund exceeds supplier refund due");
            LocalDate refundDate=date(shop,r.refundDate());
            LocalDate latest=db.queryForObject("select max(return_date) from purchase_returns where shop_id=? and purchase_id=?",LocalDate.class,shop,id);
            LocalDate latestPayment=db.queryForObject("select max(payment_date) from purchase_payments where shop_id=? and purchase_id=?",LocalDate.class,shop,id);
            if(latest==null || refundDate.isBefore(latest) || latestPayment!=null && refundDate.isBefore(latestPayment))
                throw invalid("PURCHASE_INVALID_DATE","Refund cannot predate the latest return or payment");
            db.update("""
                insert into purchase_refunds(shop_id,purchase_id,amount,refund_date,payment_method,payment_reference,reason,request_id,created_by)
                values(?,?,?,?,?,?,?,?,?)
                """,shop,id,amount,refundDate,r.paymentMethod().name(),r.paymentReference(),r.reason(),uuid(r.requestId()),actor.getUserId());
            balances(shop,id,p.path("returnedAmount").decimalValue(),p.path("paidAmount").decimalValue(),p.path("refundedAmount").decimalValue().add(amount));
            return store.detail(shop,id);
        });
    }
    public JsonNode cancel(Authentication auth,long id,Cancel r) {
        var actor=owner(auth); long shop=actor.getShopId();
        return retry(shop,"CANCEL",r.requestId(),Map.of("id",id,"body",r),()->{
            var p=store.purchase(shop,id,true); version(p,r.version());
            if(!"DRAFT".equals(p.path("status").asText())) throw conflict("PURCHASE_REVERSAL_NOT_ALLOWED","Confirmed reversals require supplier-credit accounting and are disabled");
            db.update("update purchases set status='CANCELLED',cancelled_by=?,cancelled_at=now(),cancellation_reason=?,version=version+1,updated_at=now() where shop_id=? and id=?",actor.getUserId(),r.reason(),shop,id);
            return store.detail(shop,id);
        });
    }
    public JsonNode get(Authentication auth,long id) { return store.detail(owner(auth).getShopId(),id); }
    public List<JsonNode> payments(Authentication auth,long id) {
        long shop=owner(auth).getShopId(); store.purchase(shop,id,false);
        return store.rows("select * from purchase_payments where shop_id=? and purchase_id=? order by id",shop,id);
    }
    public Page<JsonNode> list(Authentication auth,int page,int size,String search,Long supplierId,Status status,PaymentStatus paymentStatus,LocalDate from,LocalDate to) {
        long shop=owner(auth).getShopId();
        if(page<0 || size<1 || size>100 || (long)page*size>Integer.MAX_VALUE) throw invalid("INVALID_PAGINATION","page>=0 and size=1..100 required");
        var args=new ArrayList<Object>(); args.add(shop);
        StringBuilder filter=new StringBuilder(" where shop_id=?");
        if(search!=null && !search.isBlank()) { filter.append(" and (purchase_no ilike ? or invoice_no ilike ? or supplier_name_snapshot ilike ?)"); for(int i=0;i<3;i++) args.add("%"+search.trim()+"%"); }
        if(supplierId!=null) { filter.append(" and supplier_id=?"); args.add(supplierId); }
        if(status!=null) { filter.append(" and status=?"); args.add(status.name()); }
        if(paymentStatus!=null) { filter.append(" and payment_status=?"); args.add(paymentStatus.name()); }
        if(from!=null) { filter.append(" and purchase_date>=?"); args.add(from); }
        if(to!=null) { filter.append(" and purchase_date<=?"); args.add(to); }
        if(from!=null && to!=null && from.isAfter(to)) throw invalid("PURCHASE_INVALID_DATE","Invalid date range");
        long count=db.queryForObject("select count(*) from purchases"+filter,Long.class,args.toArray());
        args.add(size); args.add((long)page*size);
        return new PageImpl<>(store.rows("select * from purchases"+filter+" order by purchase_date desc,id desc limit ? offset ?",args.toArray()),PageRequest.of(page,size),count);
    }
    public JsonNode openingCost(Authentication auth,long productId,OpeningCost r) {
        var actor=owner(auth); long shop=actor.getShopId();
        return retry(shop,"OPENING_COST",r.requestId(),Map.of("productId",productId,"body",r),()->{
            Product p=product(shop,productId);
            if(p.getAverageInventoryCost()!=null) throw conflict("INVENTORY_COST_ALREADY_KNOWN","Opening cost can only initialize unknown costs");
            if(r.expectedStock()==null || p.getProductQuantityAmount().compareTo(r.expectedStock())!=0) throw conflict("PURCHASE_VERSION_CONFLICT","Stock changed; review opening valuation");
            p.setAverageInventoryCost(cost(r.averageCost())); products.flush();
            db.update("insert into purchase_cost_initializations(shop_id,product_id,stock_quantity,average_cost,reason,created_by,request_id) values(?,?,?,?,?,?,?)",
                    shop,productId,p.getProductQuantityAmount(),r.averageCost(),r.reason(),actor.getUserId(),uuid(r.requestId()));
            return store.rows("select id as product_id,product_quantity_amount as stock_quantity,average_inventory_cost from products where id=? and shop_id=?",productId,shop).getFirst();
        });
    }
    public JsonNode conversion(Authentication auth,long productId,Conversion r) {
        var actor=owner(auth); long shop=actor.getShopId();
        return retry(shop,"CONVERSION",r.requestId(),Map.of("productId",productId,"body",r),()->{
            Product p=product(shop,productId); BigDecimal factor=cost(r.factor());
            if(factor.signum()==0 || unit(p.getUnit()).isEmpty()) throw invalid("INVALID_PURCHASE_UNIT","Positive factor and product stock unit required");
            BigDecimal intrinsic=PurchaseCalculation.conversion(p.getUnit(),r.purchaseUnit(),factor);
            if(intrinsic.compareTo(factor)!=0) throw invalid("INVALID_PURCHASE_UNIT","Cannot override intrinsic unit conversion");
            db.update("""
                insert into purchase_unit_conversions(shop_id,product_id,purchase_unit,stock_unit,factor,created_by) values(?,?,?,?,?,?)
                on conflict(shop_id,product_id,purchase_unit) do update set factor=excluded.factor,stock_unit=excluded.stock_unit,created_by=excluded.created_by,updated_at=now()
                """,shop,productId,unit(r.purchaseUnit()),unit(p.getUnit()),factor,actor.getUserId());
            return store.rows("select * from purchase_unit_conversions where shop_id=? and product_id=? and purchase_unit=?",shop,productId,unit(r.purchaseUnit())).getFirst();
        });
    }
    public JsonNode requestStatus(Authentication auth,String operation,String requestId) {
        long shop=owner(auth).getShopId(); uuid(requestId);
        if(!Set.of("CREATE","UPDATE","CONFIRM","PAYMENT","CANCEL","OPENING_COST","CONVERSION","RETURN","REVERSE","REFUND").contains(operation)) throw invalid("INVALID_OPERATION","Unknown purchase operation");
        var rows=store.rows("select response_json from stock_requests where shop_id=? and request_key=?",shop,"PUR_"+operation+"_"+requestId);
        if(rows.isEmpty()) throw new PurchaseException(HttpStatus.NOT_FOUND,"PURCHASE_REQUEST_NOT_FOUND","No committed result; retry only with the same ID and payload");
        try { return new ObjectMapper().reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(rows.getFirst().path("responseJson").asText()); }
        catch(Exception e) { throw new IllegalStateException("Unable to decode request result"); }
    }
}
