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
            StockRequestService.class,StockService.class,ShopTime.class,PosReceiptService.class,PosPriceOverridePolicy.class,ProductService.class})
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
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean ShopTime time;
    @Autowired PosReceiptService pos;
    @Autowired ProductService productService;
    @MockitoBean com.binhlaig.pos.storage.FileStorageService storage;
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
        db.execute("drop table if exists purchase_refunds,purchase_return_items,purchase_returns,purchase_payments,purchase_items,purchases,purchase_number_sequences,suppliers,purchase_unit_conversions,purchase_cost_initializations cascade");
        db.execute("alter table products drop constraint if exists uq_purchase_product_shop cascade");
        db.execute("alter table products drop column average_inventory_cost");
        db.execute("alter table pos_receipt_items drop column unit_cost_at_sale,drop column cost_of_goods_sold,drop column gross_profit");
        db.execute("alter table stock_movements drop column shop_id,drop column purchase_id,drop column purchase_return_id,drop column unit_cost,drop column created_by,drop column request_id");
        db.execute("alter table stock_movements add constraint chk_stock_movement_operation check(true),add constraint chk_stock_movement_direction check(true)");
        db.execute(Files.readString(Path.of("src/main/resources/db/migration/V70__shop_purchases.sql")));
        db.execute(Files.readString(Path.of("src/main/resources/db/migration/V71__purchase_returns.sql")));
        db.execute("alter table products drop column pyi_cup_enabled");
        db.execute("alter table pos_receipt_items drop column stock_unit,drop column sale_unit_label,drop column conversion_factor_snapshot");
        db.execute(Files.readString(Path.of("src/main/resources/db/migration/V73__support_pyi_fractional_inventory_quantity.sql")));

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
    @Test void zeroStockRedOnionPurchasePreservesSellingPriceAndSnapshotsSaleCost() throws Exception {
        var ownerContext=accounts.requireOwner(owner);
        when(accounts.resolve(any())).thenReturn(ownerContext);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(owner);
        long onion;
        try {
            var created=productService.create("ONION-RED","Red onions",n("19500"),BigDecimal.ZERO,
                    null,"Vegetables","viss",ProductType.OTHER,null,null,null,
                    null,null,null,null,999L,null,null,null);
            onion=created.id();
            assertThat(created.product_quantity_amount()).isEqualByComparingTo("0");
            assertThat(created.openingBalance()).isEqualByComparingTo("0");
        } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
        var d=draft(List.of(item(onion,"10","viss","16500")),"165000");
        assertThat(quantity(onion)).isEqualByComparingTo("0");
        var c=confirm(d,null);
        assertThat(quantity(onion)).isEqualByComparingTo("10");
        assertThat(db.queryForObject("select average_inventory_cost from products where id=?",BigDecimal.class,onion)).isEqualByComparingTo("16500");
        assertThat(db.queryForObject("select product_price from products where id=?",BigDecimal.class,onion)).isEqualByComparingTo("19500");
        ReceiptCreateRequest sale=ReceiptCreateRequest.builder().requestId(key()).paymentMethod("CASH")
                .items(List.of(ReceiptItemRequest.builder().productId(""+onion).qty(n("0.10")).build())).build();
        pos.createReceipt(sale,new AuthenticatedUserInfo(1L,null,"owner","Owner","ADMIN",10L,"S10","Shop",null));
        assertThat(db.queryForObject("select unit_cost_at_sale from pos_receipt_items",BigDecimal.class)).isEqualByComparingTo("16500");
        assertThat(db.queryForObject("select cost_of_goods_sold from pos_receipt_items",BigDecimal.class)).isEqualByComparingTo("1650");
        var returned=service.returnGoods(owner,c.path("id").asLong(),new ReturnGoods(key(),c.path("version").asLong(),"Damaged",null,n("1650"),
                List.of(new ReturnItem(c.path("items").get(0).path("id").asLong(),n("0.10")))));
        confirm(draft(List.of(item(onion,"1","viss","20000")),"20000"),null);
        assertThat(db.queryForObject("select unit_cost_at_sale from pos_receipt_items",BigDecimal.class)).isEqualByComparingTo("16500");
        assertThat(db.queryForObject("select cost_of_goods_sold from pos_receipt_items",BigDecimal.class)).isEqualByComparingTo("1650");
        var examples=new ObjectMapper().createObjectNode();
        examples.put("captureType","actual service responses from isolated integration fixtures; not production data or live JWT HTTP captures");
        examples.set("draft",d); examples.set("confirmed",c); examples.set("returned",returned);
        examples.set("summary",reports.summary(owner,null,null));
        examples.set("purchasePage",new ObjectMapper().valueToTree(service.list(owner,0,15,null,null,null,null,null,null)));
        examples.set("supplierPage",new ObjectMapper().valueToTree(suppliers.list(owner,"",null,0,100)));
        Files.writeString(Path.of("target/purchase-workflow-examples.json"),new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(examples));
    }
    @Test void returnsAndRefundsPreserveGrossDocumentsAndNetSupplierBalances() throws Exception {
        var c=confirm(draft(List.of(item(product,"1","viss","3000")),"3000"),new InitialPayment(PaymentMethod.CASH,n("1000"),null,null));
        long id=c.path("id").asLong(),line=c.path("items").get(0).path("id").asLong();
        var r=new ReturnGoods(key(),c.path("version").asLong(),"Part damaged",null,n("1500"),List.of(new ReturnItem(line,n("0.5"))));
        var returned=service.returnGoods(owner,id,r);
        assertThat(returned.path("status").asText()).isEqualTo("PARTIALLY_RETURNED");
        assertThat(returned.path("grandTotal").decimalValue()).isEqualByComparingTo("3000");
        assertThat(returned.path("paidAmount").decimalValue()).isEqualByComparingTo("1000");
        assertThat(returned.path("outstandingAmount").decimalValue()).isEqualByComparingTo("500");
        assertThat(returned.path("returns").get(0).path("inventoryValue").decimalValue()).isEqualByComparingTo("1045.45454546");
        assertThat(service.returnGoods(owner,id,r)).isEqualTo(returned);
        assertThat(quantity(product)).isEqualByComparingTo("10.5");
        var settled=service.payment(owner,id,new Payment(key(),PaymentMethod.BANK_TRANSFER,n("500"),null,null,null));
        var full=service.returnGoods(owner,id,new ReturnGoods(key(),settled.path("version").asLong(),"Remaining goods returned",null,n("1500"),List.of(new ReturnItem(line,n("0.5")))));
        assertThat(full.path("status").asText()).isEqualTo("RETURNED");
        assertThat(full.path("outstandingAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(full.path("refundDueAmount").decimalValue()).isEqualByComparingTo("1500");
        assertThat(reports.outstanding(owner).getFirst().path("refundDueAmount").decimalValue()).isEqualByComparingTo("1500");
        var refund=new Refund(key(),PaymentMethod.CASH,n("1500"),null,"CREDIT-1","Supplier paid refund");
        var refunded=service.refund(owner,id,refund);
        assertThat(refunded.path("refundDueAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(refunded.path("refundedAmount").decimalValue()).isEqualByComparingTo("1500");
        assertThat(service.refund(owner,id,refund)).isEqualTo(refunded);
        assertThat(service.payments(owner,id)).hasSize(2);
        assertThat(reports.outstanding(owner)).isEmpty();
        var summary=reports.summary(owner,null,null);
        assertThat(summary.path("todayPurchaseTotal").decimalValue()).isEqualByComparingTo("3000");
        assertThat(summary.path("returnedPurchaseValue").decimalValue()).isEqualByComparingTo("3000");
        assertThat(summary.path("supplierRefunds").decimalValue()).isEqualByComparingTo("1500");
        assertThatThrownBy(()->service.refund(owner,id,new Refund(key(),PaymentMethod.CASH,n("0.01"),null,null,"Excess"))).isInstanceOf(PurchaseException.class);
        Files.writeString(Path.of("target/purchase-return-example.json"),new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(refunded));
    }
    @Test void concurrentReturnsAndRefundsAreIdempotentAndQuantityLimited() throws Exception {
        var c=confirm(draft(List.of(item(product,"2","viss","3000")),"6000"),new InitialPayment(PaymentMethod.CASH,n("6000"),null,null));
        long id=c.path("id").asLong(),line=c.path("items").get(0).path("id").asLong();
        var r=new ReturnGoods(key(),c.path("version").asLong(),"Duplicate retry",null,n("3000"),List.of(new ReturnItem(line,n("1"))));
        parallel(()->service.returnGoods(owner,id,r),()->service.returnGoods(owner,id,r));
        assertThat(quantity(product)).isEqualByComparingTo("11");
        assertThat(db.queryForObject("select count(*) from purchase_returns",Long.class)).isEqualTo(1);
        var current=service.get(owner,id);
        assertThatThrownBy(()->service.returnGoods(owner,id,new ReturnGoods(key(),current.path("version").asLong(),"Too much",null,n("6000"),List.of(new ReturnItem(line,n("2")))))).isInstanceOf(PurchaseException.class);
        var refund=new Refund(key(),PaymentMethod.CASH,n("3000"),null,null,"Refund retry");
        parallel(()->service.refund(owner,id,refund),()->service.refund(owner,id,refund));
        assertThat(db.queryForObject("select count(*) from purchase_refunds",Long.class)).isEqualTo(1);
        assertThatThrownBy(()->service.returnGoods(other,id,r)).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->service.returnGoods(cashier,id,r)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(()->service.refund(other,id,refund)).isInstanceOf(PurchaseException.class);
    }
    @Test void fullReversalRejectsInsufficientStockAndDoesNotRestoreHistoricalAverage() {
        var c=confirm(draft(List.of(item(product,"1","viss","3000")),"3000"),null);
        long id=c.path("id").asLong();
        var reversed=service.reverse(owner,id,new Reverse(key(),c.path("version").asLong(),"Wrong delivery",null,n("3000")));
        assertThat(quantity(product)).isEqualByComparingTo("10");
        assertThat(reversed.path("status").asText()).isEqualTo("RETURNED");
        assertThat(reversed.path("outstandingAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(reversed.path("returns").get(0).path("kind").asText()).isEqualTo("REVERSAL");
        assertThat(db.queryForObject("select average_inventory_cost from products where id=?",BigDecimal.class,product)).isEqualByComparingTo("2090.90909091");
        var bottle=confirm(draft(List.of(item(second,"2",db.queryForObject("select unit from products where id=?",String.class,second),"10")),"20"),null);
        new TransactionTemplate(manager).executeWithoutResult(t->stock.sell(products.findByIdAndShopIdForUpdate(second,10L).orElseThrow(),n("1"),"SALE-TEST"));
        assertThatThrownBy(()->service.reverse(owner,bottle.path("id").asLong(),new Reverse(key(),bottle.path("version").asLong(),"Cannot return sold stock",null,n("20"))))
                .isInstanceOfSatisfying(PurchaseException.class,e->assertThat(e.getCode()).isEqualTo("PURCHASE_RETURN_INSUFFICIENT_STOCK"));
        assertThat(quantity(second)).isEqualByComparingTo("1");
    }
    @Test void returnFailureAfterInventoryFlushRollsBackStockLedgersAndRequestCache() {
        var c=confirm(draft(List.of(item(product,"1","viss","3000")),"3000"),null);
        long id=c.path("id").asLong(); String request=key();
        db.execute("alter table purchases add constraint test_return_failure check(returned_amount=0)");
        try {
            assertThatThrownBy(()->service.reverse(owner,id,new Reverse(request,c.path("version").asLong(),"Injected rollback",null,n("3000"))))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(quantity(product)).isEqualByComparingTo("11");
            assertThat(db.queryForObject("select count(*) from purchase_returns",Long.class)).isZero();
            assertThat(db.queryForObject("select count(*) from stock_movements where operation='PURCHASE_RETURN'",Long.class)).isZero();
            assertThat(db.queryForObject("select count(*) from stock_requests where request_key=?",Long.class,"PUR_REVERSE_"+request)).isZero();
            assertThat(service.get(owner,id).path("status").asText()).isEqualTo("CONFIRMED");
        } finally { db.execute("alter table purchases drop constraint test_return_failure"); }
    }
    @Test void totalModeAndReturnResidualsConserveExactEnteredTotal() throws Exception {
        var input=new ObjectMapper().readValue("""
            {"productId":1,"quantity":3,"purchaseUnit":"viss","calculationMode":"TOTAL","totalPrice":10000}
            """,Item.class);
        var c=confirm(draft(List.of(new Item(product,input.quantity(),input.purchaseUnit(),input.calculationMode(),input.unitCost(),input.totalPrice())),"10000"),null);
        assertThat(c.path("items").get(0).path("lineSubtotal").decimalValue()).isEqualByComparingTo("10000");
        assertThat(c.path("items").get(0).path("unitCost").decimalValue()).isEqualByComparingTo("3333.33333333");
        long id=c.path("id").asLong(),line=c.path("items").get(0).path("id").asLong();
        for(String credit:List.of("3333.33","3333.34","3333.33"))
            c=service.returnGoods(owner,id,new ReturnGoods(key(),c.path("version").asLong(),"Return one unit",null,n(credit),List.of(new ReturnItem(line,n("1")))));
        assertThat(c.path("returnedAmount").decimalValue()).isEqualByComparingTo("10000");
        assertThat(c.path("outstandingAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(c.path("items").get(0).path("lineSubtotal").decimalValue()).isEqualByComparingTo("10000");
        assertThat(quantity(product)).isEqualByComparingTo("10");
    }
    @Test void returnsRejectExcessCreditUnknownCostAndStaleVersionWithoutWrites() {
        var c=confirm(draft(List.of(item(product,"1","viss","3000")),"3000"),null);
        long id=c.path("id").asLong(),line=c.path("items").get(0).path("id").asLong();
        assertThatThrownBy(()->service.returnGoods(owner,id,new ReturnGoods(key(),0L,"Stale",null,n("1500"),List.of(new ReturnItem(line,n("0.5")))))).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->service.returnGoods(owner,id,new ReturnGoods(key(),c.path("version").asLong(),"Excess credit",null,n("1500.01"),List.of(new ReturnItem(line,n("0.5")))))).isInstanceOf(PurchaseException.class);
        db.update("update products set average_inventory_cost=null where id=?",product);
        assertThatThrownBy(()->service.returnGoods(owner,id,new ReturnGoods(key(),c.path("version").asLong(),"Unknown cost",null,n("1500"),List.of(new ReturnItem(line,n("0.5")))))).isInstanceOf(PurchaseException.class);
        assertThat(db.queryForObject("select count(*) from purchase_returns",Long.class)).isZero();
        assertThat(quantity(product)).isEqualByComparingTo("11");
    }
    @Test void supplierLifecycleDuplicateAndIsolation() {
        suppliers.save(owner,supplier,new SupplierService.Save("S1","Updated",null,"123",null,null,null,SupplierService.Status.ACTIVE));
        assertThat(suppliers.get(owner,supplier).path("name").asText()).isEqualTo("Updated");
        assertThatThrownBy(()->suppliers.save(owner,null,new SupplierService.Save("s1","Duplicate",null,null,null,null,null,SupplierService.Status.ACTIVE))).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->suppliers.get(other,supplier)).isInstanceOf(PurchaseException.class);
        suppliers.deactivate(owner,supplier);
        assertThat(suppliers.get(owner,supplier).path("status").asText()).isEqualTo("INACTIVE");
    }
    @Test void supplierCreateDefaultsActiveAndListContainsNewSupplier() throws Exception {
        var mapper=new ObjectMapper();
        var request=mapper.readValue("""
                {"name":"Supplier Name","supplierCode":"qqqw1112","phone":null,"address":null}
                """,SupplierService.Create.class);
        var created=suppliers.create(owner,request);
        assertThat(created.path("shopId").asLong()).isEqualTo(10);
        assertThat(created.path("supplierCode").asText()).isEqualTo("QQQW1112");
        assertThat(created.path("name").asText()).isEqualTo("Supplier Name");
        assertThat(created.path("status").asText()).isEqualTo("ACTIVE");
        for(String field:List.of("phone","address","contactName","email","note"))
            assertThat(created.path(field).isNull()).isTrue();
        var page=suppliers.list(owner,"qqqw1112",SupplierService.Status.ACTIVE,0,100);
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).containsExactly(created);
        assertThat(suppliers.list(other,"qqqw1112",null,0,100).getTotalElements()).isZero();
        Files.writeString(Path.of("target/supplier-created-example.json"),mapper.writerWithDefaultPrettyPrinter().writeValueAsString(created));
    }
    @Test void supplierCreatePersistsAllOptionalFieldsAndKeepsCodeUniquenessShopScoped() {
        var request=new SupplierService.Create(" full-1 "," Supplier Name ","Contact","09123456789",
                "supplier@example.com","Market address","Delivery note",null);
        var created=suppliers.create(owner,request);
        assertThat(created.path("supplierCode").asText()).isEqualTo("FULL-1");
        assertThat(created.path("name").asText()).isEqualTo("Supplier Name");
        assertThat(created.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(created.path("contactName").asText()).isEqualTo("Contact");
        assertThat(created.path("phone").asText()).isEqualTo("09123456789");
        assertThat(created.path("email").asText()).isEqualTo("supplier@example.com");
        assertThat(created.path("address").asText()).isEqualTo("Market address");
        assertThat(created.path("note").asText()).isEqualTo("Delivery note");
        assertThatThrownBy(()->suppliers.create(owner,request)).isInstanceOf(PurchaseException.class)
                .hasMessageContaining("Supplier code already exists");
        assertThat(suppliers.create(other,request).path("shopId").asLong()).isEqualTo(20);
        assertThatThrownBy(()->suppliers.get(other,created.path("id").asLong())).isInstanceOf(PurchaseException.class);
        assertThatThrownBy(()->suppliers.create(cashier,request)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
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
        assertThat(summary.path("todayPurchaseTotal").decimalValue()).isEqualByComparingTo("3000");
        assertThat(summary.path("monthPurchaseTotal").decimalValue()).isEqualByComparingTo("3000");
        assertThat(summary.path("paidAmount").decimalValue()).isEqualByComparingTo("1000");
        assertThat(summary.path("outstandingAmount").decimalValue()).isEqualByComparingTo("2000");
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Yangon"));
        for(int i=0;i<7;i++) {
            var day=summary.path("lastSevenDays").get(i);
            assertThat(day.path("date").asText()).isEqualTo(today.minusDays(6-i).toString());
            assertThat(day.path("total").decimalValue()).isEqualByComparingTo(i==6 ? "3000" : "0");
            assertThat(day.path("purchaseTotal")).isEqualTo(day.path("total"));
        }
        assertThat(reports.outstanding(owner).getFirst().path("outstandingAmount").decimalValue()).isEqualByComparingTo("2000");
        assertThat(reports.period(owner,null,null,true).getFirst().path("purchaseTotal").decimalValue()).isEqualByComparingTo("3000");
    }
    @Test void emptyShopHasZeroCardsAndSevenIsoDaysWithoutLeakingOtherShop() {
        confirm(draft(List.of(item(product,"1","viss","3000")),"3000"),null);
        var summary=reports.summary(other,null,null);
        assertThat(summary.path("currency").asText()).isEqualTo("JPY");
        for(String field:List.of("todayPurchaseTotal","monthPurchaseTotal","paidAmount","outstandingAmount"))
            assertThat(summary.path(field).decimalValue()).isEqualByComparingTo("0");
        assertThat(summary.path("lastSevenDays")).hasSize(7);
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Tokyo"));
        for(int i=0;i<7;i++) {
            var day=summary.path("lastSevenDays").get(i);
            assertThat(day.path("date").asText()).isEqualTo(today.minusDays(6-i).toString());
            assertThat(day.path("total").decimalValue()).isEqualByComparingTo("0");
        }
        assertThat(service.list(other,0,15,null,null,null,null,null,null).getTotalElements()).isZero();
        assertThat(suppliers.list(other,"",null,0,100).getTotalElements()).isZero();
    }
    @Test void historyIncludesDraftAndCancelledUnlessStatusIsExplicitlyFiltered() {
        confirm(draft(List.of(item(product,"1","viss","1.23")),"1.23"),null);
        var cancelled=draft(List.of(item(product,"1","viss","10")),"10");
        service.cancel(owner,cancelled.path("id").asLong(),new Cancel(key(),0L,"Duplicate"));
        draft(List.of(item(product,"1","viss","20")),"20");
        var page=service.list(owner,0,15,null,null,null,null,null,null);
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getTotalPages()).isEqualTo(1);
        assertThat(service.list(owner,0,15,null,null,Status.CONFIRMED,null,null,null).getTotalElements()).isEqualTo(1);
        assertThat(reports.summary(owner,null,null).path("todayPurchaseTotal").decimalValue()).isEqualByComparingTo("1.23");
        assertThat(suppliers.list(owner,"",null,0,100).getTotalElements()).isEqualTo(1);
    }
    @Test void shopMidnightAndMonthBoundaryUseDocumentDatesWhilePaidUsesPaymentDate() {
        // Tokyo is already December; Yangon is still November at this instant.
        Instant event=Instant.parse("2026-11-30T16:30:00Z");
        doAnswer(i->event.atZone(time.zone(i.getArgument(0))).toLocalDate())
                .when(time).workDate(anyLong(),any(Instant.class));
        for(String date:List.of("2026-11-23","2026-11-24","2026-11-30")) {
            var request=new Save(key(),supplier,null,LocalDate.parse(date),null,null,null,null,null,
                    List.of(item(product,"1","viss","1.23")),n("1.23"),null);
            confirm(service.create(owner,request),new InitialPayment(PaymentMethod.CASH,n("0.23"),null,null));
        }
        var summary=reports.summary(owner,LocalDate.parse("2026-11-30"),LocalDate.parse("2026-11-30"));
        assertThat(summary.path("todayPurchaseTotal").decimalValue()).isEqualByComparingTo("1.23");
        assertThat(summary.path("monthPurchaseTotal").decimalValue()).isEqualByComparingTo("3.69");
        assertThat(summary.path("paidAmount").decimalValue()).isEqualByComparingTo("0.69");
        assertThat(summary.path("outstandingAmount").decimalValue()).isEqualByComparingTo("3.00");
        assertThat(summary.path("lastSevenDays").get(0).path("date").asText()).isEqualTo("2026-11-24");
        assertThat(summary.path("lastSevenDays").get(0).path("total").decimalValue()).isEqualByComparingTo("1.23");
        var tokyo=reports.summary(other,null,null);
        assertThat(tokyo.path("toDate").asText()).isEqualTo("2026-12-01");
        assertThat(tokyo.path("fromDate").asText()).isEqualTo("2026-12-01");
        assertThat(tokyo.path("lastSevenDays").get(6).path("date").asText()).isEqualTo("2026-12-01");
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

    @Test void fractionalPyiPurchasesConfirmReturnAndReverseExactly() {
        long rice=addProduct("Rice","pyi","0",null);
        var d=draft(List.of(new Item(rice,n("10.125"),"pyi",CalculationMode.TOTAL_PRICE,null,n("50625"))),"50625");
        assertThat(d.path("items").get(0).path("stockQuantity").decimalValue()).isEqualByComparingTo("10.125");
        var c=confirm(d,null); assertThat(quantity(rice)).isEqualByComparingTo("10.125");
        assertThat(db.queryForObject("select average_inventory_cost from products where id=?",BigDecimal.class,rice)).isEqualByComparingTo("5000.00000000");
        var r=service.returnGoods(owner,c.path("id").asLong(),new ReturnGoods(key(),c.path("version").asLong(),"Partial return",null,n("625"),
          List.of(new ReturnItem(c.path("items").get(0).path("id").asLong(),n("0.125")))));
        assertThat(quantity(rice)).isEqualByComparingTo("10.000");
        service.returnGoods(owner,c.path("id").asLong(),new ReturnGoods(key(),r.path("version").asLong(),"Return remainder",null,n("50000"),
          List.of(new ReturnItem(c.path("items").get(0).path("id").asLong(),n("10")))));
        assertThat(quantity(rice)).isEqualByComparingTo("0");
        var unit=confirm(draft(List.of(item(rice,"10.125","pyi","5000")),"50625"),null);
        assertThat(quantity(rice)).isEqualByComparingTo("10.125");
        assertThat(unit.path("grandTotal").decimalValue()).isEqualByComparingTo("50625");
        service.reverse(owner,unit.path("id").asLong(),new Reverse(key(),unit.path("version").asLong(),"Wrong delivery",null,n("50625")));
        assertThat(quantity(rice)).isEqualByComparingTo("0");
    }
    @Test void concurrentCupCheckoutRetriesAndOversellingUseExistingLocks() throws Exception {
        long rice=addProduct("Rice","pyi","0.125","5000");
        db.update("update products set pyi_cup_enabled=true,product_price=6000 where id=?",rice);
        var req=ReceiptCreateRequest.builder().requestId(key()).paymentMethod("CASH").items(List.of(
          ReceiptItemRequest.builder().productId(""+rice).qty(n("0.125")).saleUnit("CUP").saleQuantity(n("1")).build())).build();
        var actor=new AuthenticatedUserInfo(1L,null,"owner","Owner","ADMIN",10L,"S10","Shop",null);
        parallel(()->pos.createReceipt(req,actor),()->pos.createReceipt(req,actor));
        assertThat(quantity(rice)).isEqualByComparingTo("0");
        assertThat(db.queryForObject("select count(*) from pos_receipts",Long.class)).isEqualTo(1);
        assertThat(db.queryForObject("select qty from pos_receipt_items",BigDecimal.class)).isEqualByComparingTo("0.125");
        req.setRequestId(key());
        assertThatThrownBy(()->pos.createReceipt(req,actor)).isInstanceOf(ReceiptPricingException.class);
        assertThat(quantity(rice)).isEqualByComparingTo("0");
    }

    @Test void eightCupReceiptsAndVoidRestoreExactHistoricalQuantityAfterDisablingConversion() {
        long rice=addProduct("Rice","pyi","25.000","5000");
        db.update("update products set pyi_cup_enabled=true,product_price=6000 where id=?",rice);
        var actor=new AuthenticatedUserInfo(1L,null,"owner","Owner","ADMIN",10L,"S10","Shop",null);
        ReceiptResponse first=null;
        for(int i=0;i<8;i++) {
            var req=ReceiptCreateRequest.builder().requestId(key()).paymentMethod("CASH").items(List.of(
              ReceiptItemRequest.builder().productId(""+rice).qty(n("0.125")).saleUnit("CUP").saleQuantity(n("1")).build())).build();
            var receipt=pos.createReceipt(req,actor);
            if(i==0) {first=receipt;assertThat(quantity(rice)).isEqualByComparingTo("24.875");}
        }
        assertThat(quantity(rice)).isEqualByComparingTo("24.000");
        db.update("update products set pyi_cup_enabled=false where id=?",rice);
        var voided=pos.voidReceipt(first.getReceiptNo(),actor);
        assertThat(voided.getStatus()).isEqualTo("VOIDED");
        assertThat(quantity(rice)).isEqualByComparingTo("24.125");
        assertThat(voided.getItems().getFirst().getConversionFactorSnapshot()).isEqualByComparingTo("0.125");
        assertThat(voided.getItems().getFirst().getSaleQuantity()).isEqualByComparingTo("1");
        pos.voidReceipt(first.getReceiptNo(),actor);
        assertThat(quantity(rice)).isEqualByComparingTo("24.125");
    }
}
