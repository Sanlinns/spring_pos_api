package com.binhlaig.pos.modules.purchase;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.common.ShopTime;
import com.binhlaig.pos.factory.stock.FactoryStockService;
import com.binhlaig.pos.modules.product.*;
import com.binhlaig.pos.modules.supplier.SupplierService;
import com.binhlaig.pos.receipt.repository.PosReceiptRepository;
import com.binhlaig.pos.receipt.service.*;
import com.binhlaig.pos.receipt.dto.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.*;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.binhlaig.pos.modules.purchase.PurchaseDtos.*;

/** Explicitly opt-in; refuses application database names. Real PostgreSQL locks and constraints. */
@EnabledIfEnvironmentVariable(named="PURCHASE_TEST_URL",matches="jdbc:postgresql://.*")
@ActiveProfiles("purchase-test")
@SpringBootTest(classes=PurchasePostgresTest.Config.class,properties={
        "spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop","spring.jpa.open-in-view=false",
        "spring.datasource.username=postgres","spring.datasource.password=","spring.jpa.show-sql=false"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PurchasePostgresTest {
    @Configuration(proxyBeanMethods=false) @Profile("purchase-test")
    @EnableAutoConfiguration(exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
    @EntityScan(basePackageClasses={Product.class,Shop.class,com.binhlaig.pos.user.User.class,com.binhlaig.pos.receipt.entity.PosReceipt.class})
    @EnableJpaRepositories(basePackageClasses={ProductRepository.class,ShopRepository.class,PosReceiptRepository.class})
    @Import({PurchaseService.class,PurchaseReportService.class,PurchaseStore.class,SupplierService.class,
            StockRequestService.class,StockService.class,ShopTime.class,PosReceiptService.class,PosPriceOverridePolicy.class})
    static class Config {}
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        String url=System.getenv("PURCHASE_TEST_URL");
        if(!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/purchase_test")) throw new IllegalArgumentException("Dedicated local purchase_test database required");
        r.add("spring.datasource.url",()->url);
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("PURCHASE_TEST_PASSWORD",""));
    }
    @Autowired PurchaseService service;
    @Autowired PurchaseReportService reports;
    @Autowired SupplierService suppliers;
    @Autowired ProductRepository products;
    @Autowired StockService stock;
    @Autowired JdbcTemplate db;
    @Autowired PlatformTransactionManager manager;
    @Autowired PosReceiptService pos;
    @MockitoBean AccountContextService accounts;
    @MockitoBean FactoryStockService factory;
    @MockitoBean PlanLimitService limits;
    Authentication owner,other,cashier;
    long product,second,supplier;
    static BigDecimal n(String v) { return new BigDecimal(v); }
    static String key() { return UUID.randomUUID().toString(); }
    @BeforeAll void migration() throws Exception {
        // Hibernate creates the preexisting entity fixture. Execute the real additive migration
        // after removing only its new columns from this disposable fixture.
        db.execute("drop table if exists purchase_payments,purchase_items,purchases,purchase_number_sequences,suppliers,purchase_unit_conversions,purchase_cost_initializations cascade");
        db.execute("alter table products drop constraint if exists uq_purchase_product_shop cascade");
        db.execute("alter table products drop column average_inventory_cost");
        db.execute("alter table pos_receipt_items drop column unit_cost_at_sale,drop column cost_of_goods_sold,drop column gross_profit");
        db.execute("alter table stock_movements drop column shop_id,drop column purchase_id,drop column unit_cost,drop column created_by,drop column request_id");
        db.execute("alter table stock_movements add constraint chk_stock_movement_operation check(true),add constraint chk_stock_movement_direction check(true)");
        db.execute(Files.readString(Path.of("src/main/resources/db/migration/V70__shop_purchases.sql")));
    }
    @BeforeEach void fixture() {
        db.execute("truncate purchase_payments,purchase_items,purchases,purchase_number_sequences,suppliers,purchase_unit_conversions,purchase_cost_initializations,stock_movements,stock_requests,pos_receipt_items,pos_receipts,products,users,shops restart identity cascade");
        db.update("insert into shops(id,shop_code,shop_name,business_type,status,subscription_plan,region,timezone,created_at) values(10,'S10','Shop','SUPERMARKET','ACTIVE','TRIAL','MYANMAR','Asia/Yangon',now()),(20,'S20','Other','SUPERMARKET','ACTIVE','TRIAL','JAPAN','Asia/Tokyo',now())");
        db.update("insert into users(id,username,password_hash,roles,shop_id,business_type) values(1,'owner','test','ADMIN',10,'SUPERMARKET'),(2,'other','test','ADMIN',20,'SUPERMARKET')");
        owner=auth(1,10); other=auth(2,20); cashier=auth(3,10);
        when(accounts.requireOwner(any())).thenAnswer(i->{
            Authentication a=i.getArgument(0);
            if(a==null) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED);
            if(a==cashier) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
            AccountPrincipal p=(AccountPrincipal)a.getPrincipal();
            return new AccountContextService.Context(p,Shop.builder().id(p.shopId()).shopCode("S"+p.shopId()).shopName("Shop").businessType("SUPERMARKET").region(p.shopId()==10 ? ShopRegion.MYANMAR : ShopRegion.JAPAN).build(),"owner","Owner","ADMIN");
        });
        product=addProduct("Onion","viss","10","2000"); second=addProduct("Bottle","ပုလင်း","0",null);
        supplier=suppliers.save(owner,null,new SupplierService.Save("S1","Supplier",null,null,null,null,null,SupplierService.Status.ACTIVE)).path("id").asLong();
    }
    Authentication auth(long id,long shop) { return new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,id,shop,UUID.randomUUID()),null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))); }
    long addProduct(String name,String unit,String q,String cost) {
        return new TransactionTemplate(manager).execute(t->{
            Product p=Product.builder().sku(key()).name(name).productName(name).unit(unit).shopId(10L).productPrice(n("8000")).productQuantityAmount(n(q)).averageInventoryCost(cost==null ? null : n(cost)).build();
            stock.initialize(p); return products.saveAndFlush(p).getId();
        });
    }
    Item item(long id,String quantity,String unit,String cost) { return new Item(id,n(quantity),unit,CalculationMode.UNIT_COST,n(cost),null); }
    Save save(String request,List<Item> items,String total,Long version) { return new Save(request,supplier,null,null,"INV",n("0"),n("0"),n("0"),null,items,n(total),version); }
    JsonNode draft(List<Item> items,String total) { return service.create(owner,save(key(),items,total,null)); }
    JsonNode confirm(JsonNode draft,InitialPayment pay) { return service.confirm(owner,draft.path("id").asLong(),new Confirm(key(),draft.path("grandTotal").decimalValue(),draft.path("version").asLong(),pay)); }
    BigDecimal quantity(long id) { return db.queryForObject("select product_quantity_amount from products where id=?",BigDecimal.class,id); }
    @Test void supplierLifecycleDuplicateAndIsolation() {
        suppliers.save(owner,supplier,new SupplierService.Save("S1","Updated",null,"123",null,null,null,SupplierService.Status.ACTIVE));
        assertThat(suppliers.get(owner,supplier).path("name").asText()).isEqualTo("Updated");
        assertThatThrownBy(()->suppliers.save(owner,null,new SupplierService.Save("s1","Duplicate",null,null,null,null,null,SupplierService.Status.ACTIVE))).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->suppliers.get(other,supplier)).isInstanceOf(PurchaseException.class);
        suppliers.deactivate(owner,supplier);
        assertThat(suppliers.get(owner,supplier).path("status").asText()).isEqualTo("INACTIVE");
    }
    @Test void draftEditCancelAndExpectedTotals() {
        JsonNode d=draft(List.of(item(product,"20","viss","3000")),"60000");
        assertThat(quantity(product)).isEqualByComparingTo("10");
        long id=d.path("id").asLong();
        var edited=service.update(owner,id,save(key(),List.of(item(product,"10","viss","3000")),"30000",0L));
        assertThat(edited.path("version").asLong()).isEqualTo(1);
        service.cancel(owner,id,new Cancel(key(),1L,"Not needed"));
        assertThat(quantity(product)).isEqualByComparingTo("10");
        assertThatThrownBy(()->draft(List.of(item(product,"1","viss","3000")),"2999")).isInstanceOf(PurchaseException.class);
    }
    @Test void confirmationAveragePaymentAndIdempotency() {
        Save request=save(key(),List.of(item(product,"20","viss","3000")),"60000",null);
        JsonNode d=service.create(owner,request); long id=d.path("id").asLong();
        assertThat(service.create(owner,request)).isEqualTo(d);
        Confirm c=new Confirm(key(),n("60000"),0L,new InitialPayment(PaymentMethod.CASH,n("20000"),null,null));
        var result=service.confirm(owner,id,c);
        assertThat(service.confirm(owner,id,c)).isEqualTo(result);
        assertThat(quantity(product)).isEqualByComparingTo("30");
        assertThat(db.queryForObject("select average_inventory_cost from products where id=?",BigDecimal.class,product)).isEqualByComparingTo("2666.66666667");
        assertThat(result.path("paymentStatus").asText()).isEqualTo("PARTIAL");
        Payment pay=new Payment(key(),PaymentMethod.BANK_TRANSFER,n("40000"),null,null,null);
        var paid=service.payment(owner,id,pay); assertThat(paid.path("paymentStatus").asText()).isEqualTo("PAID");
        assertThat(service.payment(owner,id,pay)).isEqualTo(paid);
        assertThat(service.payments(owner,id)).hasSize(2);
        assertThat(quantity(product)).isEqualByComparingTo("30");
        assertThatThrownBy(()->service.payment(owner,id,new Payment(pay.requestId(),PaymentMethod.CASH,n("1"),null,null,null))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(()->service.payment(owner,id,new Payment(key(),PaymentMethod.CASH,n("1"),null,null,null))).isInstanceOf(PurchaseException.class);
    }
    @Test void repeatedLinesConversionsAndLandedAllocation() {
        service.conversion(owner,second,new Conversion(key(),"carton",n("24")));
        var d=draft(List.of(item(product,"75","kyattha","30"),item(product,"2.5","viss","3000"),item(second,"2","carton","24000")),"57750");
        confirm(d,null);
        assertThat(quantity(product)).isEqualByComparingTo("13.25"); assertThat(quantity(second)).isEqualByComparingTo("48");
        assertThat(db.queryForObject("select count(*) from stock_movements where operation='PURCHASE_IN'",Long.class)).isEqualTo(2);
    }
    @Test void rollbackUnknownCostAndSafeInitialization() {
        db.update("update products set average_inventory_cost=null,product_quantity_amount=1,total_stock=1 where id=?",second);
        var d=draft(List.of(item(product,"1","viss","3000"),item(second,"1","ပုလင်း","2000")),"5000");
        assertThatThrownBy(()->confirm(d,new InitialPayment(PaymentMethod.CASH,n("5000"),null,null))).isInstanceOf(PurchaseException.class);
        assertThat(quantity(product)).isEqualByComparingTo("10");
        assertThat(service.get(owner,d.path("id").asLong()).path("status").asText()).isEqualTo("DRAFT");
        assertThat(db.queryForObject("select count(*) from stock_movements",Long.class)).isZero();
        service.openingCost(owner,second,new OpeningCost(key(),n("1"),n("1000"),"Reviewed invoice"));
        confirm(d,null); assertThat(quantity(second)).isEqualByComparingTo("2");
    }
    @Test void crossShopAndCashierCannotMutate() {
        var d=draft(List.of(item(product,"1","viss","3000")),"3000"); long id=d.path("id").asLong();
        assertThatThrownBy(()->service.get(other,id)).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->service.payments(other,id)).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->service.confirm(other,id,new Confirm(key(),n("3000"),0L,null))).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->service.get(cashier,id)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(()->service.get(null,id)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(()->service.create(other,save(key(),List.of(item(product,"1","viss","3000")),"3000",null))).isInstanceOf(PurchaseException.class);
    }
    @Test void concurrentDuplicateConfirmationAndOverpayment() throws Exception {
        var d=draft(List.of(item(product,"20","viss","3000")),"60000"); long id=d.path("id").asLong();
        Confirm c=new Confirm(key(),n("60000"),0L,null);
        parallel(()->service.confirm(owner,id,c),()->service.confirm(owner,id,c));
        assertThat(quantity(product)).isEqualByComparingTo("30");
        var results=parallel(()->attempt(()->service.payment(owner,id,new Payment(key(),PaymentMethod.CASH,n("40000"),null,null,null))),
                ()->attempt(()->service.payment(owner,id,new Payment(key(),PaymentMethod.CASH,n("40000"),null,null,null))));
        assertThat(results).containsExactlyInAnyOrder(true,false);
        assertThat(service.get(owner,id).path("paidAmount").decimalValue()).isEqualByComparingTo("40000");
    }
    boolean attempt(Runnable action) { try { action.run();return true; } catch(PurchaseException e) { return false; } }
    <T> List<T> parallel(Callable<T> a,Callable<T> b) throws Exception {
        try(var pool=Executors.newFixedThreadPool(2)) { var start=new CountDownLatch(1);
            Future<T> x=pool.submit(()->{start.await();return a.call();}); Future<T> y=pool.submit(()->{start.await();return b.call();});
            start.countDown(); return List.of(x.get(20,TimeUnit.SECONDS),y.get(20,TimeUnit.SECONDS)); }
    }
    @Test void concurrentCheckoutSnapshotsCostAndKeepsStockCorrect() throws Exception {
        var d=draft(List.of(item(product,"20","viss","3000")),"60000");
        ReceiptCreateRequest sale=ReceiptCreateRequest.builder().requestId(key()).paymentMethod("CASH")
                .items(List.of(ReceiptItemRequest.builder().productId(Long.toString(product)).qty(n("5")).build())).build();
        var user=AuthenticatedUserInfo.builder().shopId(10L).userId(1L).name("Owner").role("ADMIN").build();
        parallel(()->confirm(d,null),()->pos.createReceipt(sale,user));
        assertThat(quantity(product)).isEqualByComparingTo("25");
        BigDecimal captured=db.queryForObject("select unit_cost_at_sale from pos_receipt_items",BigDecimal.class);
        assertThat(captured).isIn(n("2000.00000000"),n("2666.66666667"));
        assertThat(db.queryForObject("select cost_of_goods_sold from pos_receipt_items",BigDecimal.class)).isEqualByComparingTo(captured.multiply(n("5")));
    }
    @Test void reportsExcludeDraftAndCancellationAndFillDays() {
        confirm(draft(List.of(item(product,"1","viss","3000")),"3000"),new InitialPayment(PaymentMethod.CASH,n("1000"),null,null));
        var d=draft(List.of(item(product,"1","viss","9999")),"9999");
        service.cancel(owner,d.path("id").asLong(),new Cancel(key(),0L,"Cancelled"));
        draft(List.of(item(product,"1","viss","9999")),"9999");
        var summary=reports.summary(owner,null,null);
        assertThat(summary.path("lastSevenDays")).hasSize(7);
        assertThat(summary.path("totals").get(0).path("todayPurchaseTotal").decimalValue()).isEqualByComparingTo("3000");
        assertThat(reports.outstanding(owner).getFirst().path("outstandingAmount").decimalValue()).isEqualByComparingTo("2000");
        assertThat(reports.period(owner,null,null,true).getFirst().path("purchaseTotal").decimalValue()).isEqualByComparingTo("3000");
    }
    @Test void totalPriceModeDiscountLandedCostsAndFreeItems() {
        var inputs=List.of(new Item(product,n("3"),"viss",CalculationMode.TOTAL_PRICE,null,n("10000")),item(second,"2","ပုလင်း","1000"));
        var d=service.create(owner,new Save(key(),null,"Local market",null,null,n("1000"),n("300"),n("200"),"Acquisition freight",inputs,n("11500"),null));
        BigDecimal landed=BigDecimal.ZERO; for(var item:d.path("items")) landed=landed.add(item.path("landedCost").decimalValue());
        assertThat(landed).isEqualByComparingTo("11500");
        var confirmed=confirm(d,new InitialPayment(PaymentMethod.MOBILE_PAY,n("11500"),null,null));
        assertThat(confirmed.path("paymentStatus").asText()).isEqualTo("PAID");
        var free=service.create(owner,new Save(key(),null,null,null,null,null,n("1"),null,null,List.of(item(second,"1","ပုလင်း","0")),n("1"),null));
        assertThat(free.path("items").get(0).path("landedCost").decimalValue()).isEqualByComparingTo("1");
    }
    @Test void invalidInputsAndChangedRequestPayloadDoNotMutate() {
        for(Item input:List.of(item(product,"0","viss","1000"),item(product,"1","viss","-1"),item(second,"0.5","ပုလင်း","1000"),item(second,"1","carton","1000")))
            assertThatThrownBy(()->draft(List.of(input),"1000")).isInstanceOf(PurchaseException.class);
        String key=key(); var r=save(key,List.of(item(product,"1","viss","1000")),"1000",null);
        var d=service.create(owner,r);
        assertThatThrownBy(()->service.create(owner,save(key,List.of(item(product,"2","viss","1000")),"2000",null)))
                .isInstanceOfSatisfying(PurchaseException.class,e->assertThat(e.getCode()).isEqualTo("IDEMPOTENCY_CONFLICT"));
        assertThat(service.requestStatus(owner,"CREATE",key).path("id").asLong()).isEqualTo(d.path("id").asLong());
        assertThatThrownBy(()->service.confirm(owner,d.path("id").asLong(),new Confirm(key(),n("1000"),0L,new InitialPayment(PaymentMethod.CASH,n("1001"),null,null))))
                .isInstanceOf(PurchaseException.class);
        assertThat(quantity(product)).isEqualByComparingTo("10");
    }
    @Test void unknownSaleCostStaysUnknownAndKnownCostDoesNotChangeWithLaterPurchase() {
        ReceiptCreateRequest sale=ReceiptCreateRequest.builder().requestId(key()).paymentMethod("CASH")
                .items(List.of(ReceiptItemRequest.builder().productId(Long.toString(product)).qty(n("1")).build())).build();
        var user=AuthenticatedUserInfo.builder().shopId(10L).userId(1L).name("Owner").role("ADMIN").build();
        pos.createReceipt(sale,user);
        confirm(draft(List.of(item(product,"1","viss","5000")),"5000"),null);
        assertThat(db.queryForObject("select unit_cost_at_sale from pos_receipt_items",BigDecimal.class)).isEqualByComparingTo("2000");
        db.update("update products set average_inventory_cost=null where id=?",product);
        sale.setRequestId(key()); pos.createReceipt(sale,user);
        assertThat(db.queryForObject("select count(*) from pos_receipt_items where unit_cost_at_sale is null and gross_profit is null",Long.class)).isEqualTo(1);
    }
}
