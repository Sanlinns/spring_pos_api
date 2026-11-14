package com.binhlaig.pos.factory.finance;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real PostgreSQL migrations, JDBC and transaction boundaries; isolated disposable schemas. */
@EnabledIfEnvironmentVariable(named="FINANCE_TEST_URL",matches="jdbc:postgresql://.*?/costing_test")
class FinancePostgresTest {
    JdbcTemplate db;TransactionTemplate tx;FinanceService service;String schema;
    Authentication auth,other;LocalDate day=LocalDate.of(2026,1,2);
    @BeforeEach void setup(){
        schema="finance_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(System.getenv("FINANCE_TEST_URL")+"?currentSchema="+schema,"postgres",System.getenv().getOrDefault("FINANCE_TEST_PASSWORD",""));
        db=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));db.execute("create schema "+schema);
        db.execute("create table shops(id bigint primary key,shop_code text,shop_name text,business_type text);create table users(id bigint primary key,username text,password_hash text,shop_id bigint,roles text);create table products(id bigint primary key,shop_id bigint);create table login_sessions(id uuid);create table consumed_refresh_tokens(id uuid)");
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).baselineOnMigrate(true).baselineVersion("35").load().migrate();
        db.execute("""
            insert into shops values(10,'TEN','Factory','FACTORY'),(20,'TWENTY','Other','FACTORY');
            insert into users values(7,'owner','unused',10,'ADMIN'),(8,'other','unused',20,'ADMIN');
            insert into factory_customers(id,shop_id,type,code,name) values('00000000-0000-0000-0000-000000000001',10,'SHOP','BUYER','Buyer');
            insert into factory_costing_sheets(id,shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(1,10,'Product','MMK',1,7,now(),now());
            insert into factory_costing_items(id,costing_sheet_id,client_item_id,display_order,inputs) values(1,1,'one',0,'{}');
            insert into factory_warehouses(id,shop_id,name) values(1,10,'Main');
            insert into factory_locations(id,shop_id,warehouse_id,name) values(1,10,1,'Shelf');
            """);
        var users=mock(UserRepository.class);var shops=mock(ShopRepository.class);
        for(long shop:List.of(10L,20L)){
            long actor=shop==10?7:8;
            when(users.findById(actor)).thenReturn(Optional.of(User.builder().id(actor).shopId(shop).role(Role.ADMIN).build()));
            when(shops.findById(shop)).thenReturn(Optional.of(Shop.builder().id(shop).businessType("FACTORY").timezone("Asia/Yangon").build()));
        }
        service=new FinanceService(db,new ObjectMapper().findAndRegisterModules(),users,shops);auth=auth(7,10,"ROLE_ADMIN");other=auth(8,20,"ROLE_ADMIN");
    }
    Authentication auth(long actor,long shop,String role){return new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,actor,shop,UUID.randomUUID()),null,List.of(new SimpleGrantedAuthority(role)));}
    @AfterEach void cleanup(){if(db!=null)db.execute("drop schema if exists "+schema+" cascade");}
    UUID order(String total,String currency){return order(total,currency,day,"CONFIRMED");}
    UUID order(String total,String currency,LocalDate date,String status){
        UUID id=UUID.randomUUID();
        db.update("insert into factory_orders(id,shop_id,buyer_id,import_payload,document,created_by,status) values(?,10,'00000000-0000-0000-0000-000000000001','{}',jsonb_build_object('deliveryDate',?::text,'currency',?::text,'total',?::text),7,?)",id,date.toString(),currency,total,status);return id;
    }
    void receipt(String price){
        db.update("""
            insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by,stock_kind)
            values(1,10,1,1,0,jsonb_build_object('bulk',jsonb_build_object('purchaseCostPerPackage',?::text)),'FC-1-1',10,10,1,'MMK','bag','BULK',1,1,?,7,7,'BULK')
            """,price,day);
        db.execute("insert into factory_bulk_receipt_details values(10,1,10,100);update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7 where id=1");
    }
    FinanceService.Preview preview(){return service.preview(auth,day);}
    Map<?,?> close(FinanceService.Preview p){return (Map<?,?>)tx.execute(t->service.close(auth,new FinanceService.Close(day,p.previewToken())));}
    long count(String table){return db.queryForObject("select count(*) from "+table,Long.class);}
    @Test void normalCloseUsesPurchaseValueAndNeverDispatchCount(){
        order("100000","MMK");receipt("6000");order("900000","MMK",day,"DRAFT");order("500000","MMK",day,"CANCELLED");order("2000","MMK",day.plusDays(1),"CONFIRMED");
        var p=preview();assertThat(p.totals()).containsExactly(new FinanceService.Total("MMK","100000","60000","24000"));
        var closed=close(p);assertThat(closed.get("totals")).isEqualTo(p.totals());assertThat(count("factory_finance_sources")).isEqualTo(2);
        assertThat(close(p)).isEqualTo(closed);assertThat(count("factory_finance_closes")).isEqualTo(1);
    }
    @Test void emptyDayIsClosable(){var p=preview();assertThat(p.emptyDay()).isTrue();assertThat(p.label()).isEqualTo("စာရင်းမရှိ");assertThat(close(p).get("emptyDay")).isEqualTo(true);assertThat(count("factory_finance_totals")).isZero();}
    @Test void mixedCurrencyAndExactDecimals(){order("100000","MMK");order("12.34","JPY");receipt("6000");assertThat(preview().totals()).containsExactly(new FinanceService.Total("JPY","12.34","0","1.851"),new FinanceService.Total("MMK","100000","60000","24000"));close(preview());}
    @Test void incompleteOrderAndPurchaseCostAreNotZero(){
        UUID id=order(null,"MMK");receipt(null);var p=preview();assertThat(p.canClose()).isFalse();assertThat(p.issues()).extracting(FinanceService.Issue::sourceId).contains(id.toString(),"1");
        assertThatThrownBy(()->close(p)).hasMessage("INCOMPLETE_SOURCES");assertThat(count("factory_finance_closes")).isZero();
    }
    @Test void missingCurrencyIsReported(){order("1",null);assertThat(preview().issues()).extracting(FinanceService.Issue::reason).contains("Missing or invalid currency");}
    @Test void missingBulkDetailsAreReported(){receipt("6000");db.execute("alter table factory_bulk_receipt_details disable trigger user;delete from factory_bulk_receipt_details;alter table factory_bulk_receipt_details enable trigger user");assertThat(preview().canClose()).isFalse();}
    @Test void stalePreviewRejectsAddedIdsAndChangedValues(){
        var p=preview();UUID id=order("100000","MMK");assertThatThrownBy(()->close(p)).hasMessage("STALE_PREVIEW");var stale=preview();
        // Simulate an administrative source correction; finance must still detect it.
        db.execute("alter table factory_orders disable trigger user");db.update("update factory_orders set document=jsonb_set(document,'{total}','\"999\"') where id=?",id);db.execute("alter table factory_orders enable trigger user");
        assertThatThrownBy(()->close(stale)).hasMessage("STALE_PREVIEW");assertThat(count("factory_finance_sources")).isZero();
    }
    @Test void concurrentCloseAndRetryHaveOneSnapshot() throws Exception {
        order("100000","MMK");receipt("6000");var p=preview();var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
        try{Callable<Map<?,?>> task=()->{gate.await();return close(p);};var a=pool.submit(task);var b=pool.submit(task);gate.countDown();assertThat(a.get(20,TimeUnit.SECONDS)).isEqualTo(b.get(20,TimeUnit.SECONDS));assertThat(count("factory_finance_closes")).isEqualTo(1);assertThat(count("factory_finance_sources")).isEqualTo(2);}finally{pool.shutdownNow();}
    }
    @Test void crossShopAndNonOwnerAccess(){
        order("100000","MMK");var closed=close(preview());UUID id=(UUID)closed.get("id");
        assertThatThrownBy(()->service.detail(other,id)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
        assertThat(service.preview(other,day).emptyDay()).isTrue();
        assertThatThrownBy(()->service.preview(auth(7,10,"ROLE_STAFF"),day)).hasMessageContaining("403");
    }
    @Test void closedSnapshotsStayStableAndLateSourcesAreExplicit(){
        UUID original=order("100000","MMK");receipt("6000");var closed=close(preview());UUID id=(UUID)closed.get("id");
        db.execute("alter table factory_orders disable trigger user;alter table factory_receivings disable trigger user");
        db.update("delete from factory_orders where id=?",original);db.execute("update factory_receivings set snapshot='{}';alter table factory_orders enable trigger user;alter table factory_receivings enable trigger user");
        UUID late=order("500","MMK");var detail=(Map<?,?>)service.detail(auth,id);
        assertThat(detail.get("totals")).isEqualTo(closed.get("totals"));assertThat(detail.get("sources")).isEqualTo(closed.get("sources"));
        assertThat(detail.get("lateSources").toString()).contains(late.toString()).doesNotContain(original.toString());
        assertThatThrownBy(()->close(preview())).hasMessage("DAY_ALREADY_CLOSED");
    }
    @Test void futureDateIsRejected(){assertThatThrownBy(()->service.preview(auth,LocalDate.now(ZoneId.of("Asia/Yangon")).plusDays(1))).hasMessageContaining("Future");}
    @Test void apiContractUsesDecimalStringsAndConflictStatus() throws Exception {
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new FinanceController(service))
                .setControllerAdvice(new com.binhlaig.pos.common.GlobalExceptionHandler()).build();
        var mapper=new ObjectMapper().findAndRegisterModules();
        var before=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/factory/finance/daily/preview").param("date",day.toString()).principal(auth))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        String token=mapper.readTree(before.getResponse().getContentAsString()).path("previewToken").asText();
        order("100000","MMK");receipt("6000");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/factory/finance/daily/close").principal(auth)
                .contentType("application/json").content(mapper.writeValueAsString(new FinanceService.Close(day,token))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("STALE_PREVIEW"));
        var closed=close(preview());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/factory/finance/closes/"+closed.get("id")).principal(auth))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totals[0].estimatedProfit").value("24000"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/factory/finance/closes").principal(other))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totalElements").value(0));
    }
    @Test void failureRollsBackCloseTotalsAndSources(){
        order("1","MMK");var p=preview();db.execute("create function fail_finance() returns trigger language plpgsql as $$ begin raise exception 'simulated failure'; end $$;create trigger fail_finance before insert on factory_finance_sources for each row execute function fail_finance()");
        assertThatThrownBy(()->close(p)).hasMessageContaining("simulated failure");assertThat(count("factory_finance_closes")).isZero();assertThat(count("factory_finance_totals")).isZero();assertThat(count("factory_finance_sources")).isZero();
    }
    @Test void databaseEnforcesSnapshotImmutabilityAndUniqueness(){
        order("1","MMK");var closed=close(preview());UUID id=(UUID)closed.get("id");
        assertThatThrownBy(()->db.execute("update factory_finance_totals set income=2")).hasMessageContaining("immutable");
        assertThatThrownBy(()->db.execute("delete from factory_finance_sources")).hasMessageContaining("immutable");
        assertThatThrownBy(()->db.update("insert into factory_finance_sources select * from factory_finance_sources where close_id=?",id)).hasMessageContaining("duplicate key");
    }
}
