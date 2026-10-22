package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.rawmaterial.*;
import com.binhlaig.pos.factory.rawmaterial.RawReceivingBatchDtos.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.user.User;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Uses the same disposable PostgreSQL fixture as the raw inventory acceptance tests. */
@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class RawReceivingBatchPostgresTest {
 RawMaterialPostgresTest f;RawReceivingBatchService service;
 ObjectMapper json=new ObjectMapper().findAndRegisterModules();CostingCalculator calculator=new CostingCalculator();
 long sheet;List<Long> items=new ArrayList<>(),mappings=new ArrayList<>();
 @BeforeEach void setup() throws Exception {
  f=new RawMaterialPostgresTest();f.setup();
  service=new RawReceivingBatchService(f.db,f.service,new RawCostingSourceService(f.db,json,calculator));
  sheet=group(10,"Onions");
  for(long item:items)mappings.add(f.run(()->service.map(f.auth,"mapping-"+item,new Mapping(sheet,item,f.material,1L))).path("id").asLong());
 }
 @AfterEach void cleanup(){if(f!=null)f.cleanup();}
 long group(int count,String title) throws Exception {
  long id=f.db.queryForObject("insert into factory_costing_sheets(shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(10,?,'MMK',1,7,now(),now()) returning id",Long.class,title);
  for(int n=0;n<count;n++) {
   var input=CostingCalculatorTest.input("clientItemId","product-"+n,"product",title+" "+n,"containers",2,"weightKg",20,"lossKg",2,"purchasePriceMode","container","purchase",100,"processing",30);
   long item=f.db.queryForObject("insert into factory_costing_items(costing_sheet_id,client_item_id,display_order,inputs,snapshot) values(?,?,?,?::jsonb,?::jsonb) returning id",Long.class,id,input.clientItemId(),n,json.writeValueAsString(input),json.writeValueAsString(calculator.calculate(input)));
   items.add(item);
  }
  f.db.update("update factory_costing_sheets set status='FINALIZED',finalized_at=now(),version=1 where id=?",id);return id;
 }
 Line line(int n,boolean arrived) {return line(n,arrived?"20.000":null,arrived?"2":null,arrived?"31.000001":null);}
 Line line(int n,String qty,String packages,String cost) {
  return new Line(mappings.get(n),new BigDecimal(qty==null?"20.000":qty),packages==null?null:new BigDecimal(packages),qty==null?null:new BigDecimal(qty),cost==null?null:new BigDecimal(cost),"Aung Trading","BATCH-"+n,1L,1L,LocalDate.of(2026,10,22),null,null,null);
 }
 Create request(String trip,List<Line> lines){return new Create(sheet,1L,trip,new BigDecimal("15.000000"),"Trip expense once",lines);}
 JsonNode create(String key,Create request){return f.run(()->service.create(f.auth,key,request));}
 Selection selection(JsonNode batch,int... indices) {
  var versions=new ArrayList<ItemVersion>();for(int n:indices){var item=batch.path("items").get(n);versions.add(new ItemVersion(item.path("id").asLong(),item.path("version").asLong()));}
  return new Selection(batch.path("version").asLong(),versions);
 }
 JsonNode confirm(JsonNode batch,String key,int... indices){return f.run(()->service.transition(f.auth,batch.path("id").asLong(),key,selection(batch,indices),true));}
 @Test void tenProductsPartialArrivalAndFlexiblePackageCountsWithoutProductionLoss() {
  var lines=new ArrayList<Line>();lines.add(line(0,"10.000","1","31.000001"));lines.add(line(1,"50.000","5","31.000001"));for(int n=2;n<10;n++)lines.add(line(n,n<7));
  var draft=create("create-ten-products",request("TRIP-001",lines));assertThat(f.balance()).isEqualByComparingTo("0");
  assertThat(draft.path("items").get(9).path("actual_quantity").isNull()).isTrue();
  var confirmed=confirm(draft,"confirm-seven-products",0,1,2,3,4,5,6);
  assertThat(f.balance()).isEqualByComparingTo("160");assertThat(f.movements()).isEqualTo(7);
  assertThat(confirmed.path("confirmed_items").asInt()).isEqualTo(7);
  assertThat(confirmed.path("confirmed_actual_cost").decimalValue()).isEqualByComparingTo("232.000007");
  var snapshot=confirmed.path("items").get(0).path("costing_snapshot");
  assertThat(snapshot.path("referenceQuantity").decimalValue()).isEqualByComparingTo("20");
  assertThat(snapshot.path("inputs").path("lossKg").decimalValue()).isEqualByComparingTo("2");
  assertThat(snapshot.path("calculation").path("values").path("purchaseTotal").decimalValue()).isEqualByComparingTo("200");
  assertThat(snapshot.path("calculation").path("values").path("materialCost").decimalValue()).isEqualByComparingTo("230");
  assertThat(f.db.queryForObject("select count(*) from factory_finished_balances",Long.class)).isZero();
  assertThat(f.db.queryForObject("select count(*) from factory_finished_movements",Long.class)).isZero();
 }
 @Test void unarrivedCannotConfirmAndDraftUpdateKeepsExactTotalCost() {
  var draft=create("create-unarrived",request("TRIP-002",List.of(line(0,false))));long id=draft.path("id").asLong();long receipt=draft.path("items").get(0).path("id").asLong();
  assertThatThrownBy(()->confirm(draft,"confirm-unarrived",0)).hasMessageContaining("Record arrived");
  assertThatThrownBy(()->f.run(()->f.service.confirm(f.auth,receipt,"legacy-confirm-unarrived",new RawMaterialDtos.Version(0L)))).hasMessageContaining("Record arrived");
  var updated=f.run(()->service.update(f.auth,id,receipt,new Update(0L,0L,1L,line(0,"3.000","1","10.000000"))));
  assertThat(updated.path("version").asLong()).isEqualTo(1);
  var done=confirm(updated,"confirm-arrived",0);assertThat(done.path("confirmed_actual_cost").decimalValue()).isEqualByComparingTo("25");
  var single=f.service.get(f.auth,receipt);assertThat(single.path("purchase_value").decimalValue()).isEqualByComparingTo("10");assertThat(single.path("purchase_cost_per_unit").decimalValue()).isEqualByComparingTo("3.333333");
  assertThatThrownBy(()->f.run(()->service.update(f.auth,id,receipt,new Update(done.path("version").asLong(),2L,1L,line(0,true))))).hasMessageContaining("Only draft");
 }
 @Test void retriesTripUniquenessAndSelectedItemsCannotBePostedTwice() {
  var request=request("TRIP-003",List.of(line(0,true),line(1,true)));var draft=create("create-retry-batch",request);
  assertThat(create("create-retry-batch",request)).isEqualTo(draft);
  assertThatThrownBy(()->create("create-retry-batch",request("OTHER-TRIP",request.items()))).hasMessageContaining("different payload");
  assertThatThrownBy(()->create("create-trip-again",request)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  var done=confirm(draft,"confirm-retry-batch",0);
  assertThat(confirm(draft,"confirm-retry-batch",0)).isEqualTo(done);
  var allDone=confirm(done,"confirm-remaining",1);
  assertThat(allDone.path("recognized_trip_expense").decimalValue()).isEqualByComparingTo("15");
  assertThat(allDone.path("confirmed_actual_cost").decimalValue()).isEqualByComparingTo("77.000002");assertThat(f.movements()).isEqualTo(2);
  assertThatThrownBy(()->confirm(allDone,"confirm-twice",0)).hasMessageContaining("Only draft");
 }
 @Test void selectedConfirmationRollsBackAllItemsOnFailure() {
  var draft=create("create-atomic-batch",request("TRIP-004",List.of(line(0,true),line(1,false))));
  assertThatThrownBy(()->confirm(draft,"confirm-atomic-batch",0,1)).hasMessageContaining("Record arrived");
  assertThat(f.balance()).isEqualByComparingTo("0");assertThat(f.movements()).isZero();
  assertThat(service.get(f.auth,draft.path("id").asLong()).path("version").asLong()).isZero();
 }
 @Test void concurrentDifferentKeysAndConcurrentSameKeyPostOnce() throws Exception {
  for(boolean sameKey:List.of(false,true)) {
   var draft=create("create-concurrent-"+sameKey,request("TRIP-CONCURRENT-"+sameKey,List.of(line(0,true))));var gate=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
   try {var first=pool.submit(()->{gate.await();try{return confirm(draft,"confirm-concurrent-a-"+sameKey,0);}catch(Exception e){return null;}});
    var second=pool.submit(()->{gate.await();try{return confirm(draft,(sameKey?"confirm-concurrent-a-":"confirm-concurrent-b-")+sameKey,0);}catch(Exception e){return null;}});gate.countDown();
    var a=first.get(15,TimeUnit.SECONDS);var b=second.get(15,TimeUnit.SECONDS);if(sameKey)assertThat(a).isNotNull().isEqualTo(b);else assertThat((a==null)^(b==null)).isTrue();
   }finally{pool.shutdownNow();}
  }
  assertThat(f.balance()).isEqualByComparingTo("40");assertThat(f.movements()).isEqualTo(2);
 }
 @Test void sourceVersionChangesAndLaterCostingCopiesDoNotRewriteSnapshots() throws Exception {
  var draft=create("create-snapshots",request("TRIP-005",List.of(line(0,true),line(1,true))));var done=confirm(draft,"confirm-snapshot",0);String snapshot=done.path("items").get(0).path("costing_snapshot").toString();
  // A source version change invalidates outstanding drafts without changing already confirmed snapshots.
  f.db.update("update factory_costing_sheets set version=version+1 where id=?",sheet);
  assertThatThrownBy(()->confirm(done,"confirm-stale-source",1)).hasMessageContaining("Costing source changed");
  long receipt=done.path("items").get(1).path("id").asLong();var refreshed=f.run(()->service.update(f.auth,done.path("id").asLong(),receipt,new Update(done.path("version").asLong(),0L,2L,line(1,true))));
  var both=confirm(refreshed,"confirm-refreshed-source",1);assertThat(both.path("items").get(0).path("costing_snapshot").toString()).isEqualTo(snapshot);
  long newer=group(1,"Revised costing");long item=items.getLast();
  var mapped=f.run(()->service.map(f.auth,"mapping-revised-copy",new Mapping(newer,item,f.material,1L)));assertThat(mapped.path("material_id").asLong()).isEqualTo(f.material);
  assertThat(service.get(f.auth,draft.path("id").asLong()).path("items").get(0).path("costing_snapshot").toString()).isEqualTo(snapshot);
  assertThatThrownBy(()->f.db.update("update factory_raw_receivings set costing_snapshot='{}' where id=?",done.path("items").get(0).path("id").asLong())).hasMessageContaining("immutable");
 }
 @Test void finalizedValidSourcesAndExplicitUnitMappingAreRequired() {
  assertThat(service.selectable(f.auth,sheet,0,20).getTotalElements()).isEqualTo(10);
  assertThat(service.selectable(f.auth,sheet,1,7).getContent()).hasSize(3);
  long draft=f.db.queryForObject("insert into factory_costing_sheets(shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(10,'Draft','MMK',1,7,now(),now()) returning id",Long.class);
  assertThatThrownBy(()->f.run(()->service.map(f.auth,"mapping-draft-source",new Mapping(draft,items.getFirst(),f.material,0L)))).hasMessageContaining("Finalized");
  long pcs=((Number)f.run(()->f.service.saveMaterial(f.auth,null,new RawMaterialDtos.Material("Pieces",RawMaterialDtos.Unit.PCS,true,null))).get("id")).longValue();
  assertThatThrownBy(()->f.run(()->service.map(f.auth,"mapping-wrong-unit",new Mapping(sheet,items.getFirst(),pcs,1L)))).hasMessageContaining("unit");
  assertThatThrownBy(()->f.run(()->service.map(f.auth,"mapping-stale-version",new Mapping(sheet,items.getFirst(),f.material,99L)))).hasMessageContaining("changed");
 }
 @Test void partialCancellationNoStockAndLegacyVersionReconciliation() {
  var draft=create("create-cancel-batch",request("TRIP-006",List.of(line(0,true),line(1,false))));
  var cancelled=f.run(()->service.transition(f.auth,draft.path("id").asLong(),"cancel-unarrived",selection(draft,1),false));
  assertThat(f.balance()).isEqualByComparingTo("0");assertThat(cancelled.path("recognized_trip_expense").decimalValue()).isZero();
  assertThatThrownBy(()->confirm(draft,"confirm-stale-batch",0)).hasMessageContaining("changed");
  var done=confirm(cancelled,"confirm-after-cancel",0);assertThat(f.balance()).isEqualByComparingTo("20");
  assertThat(done.path("items").get(1).path("status").asText()).isEqualTo("CANCELLED");
 }
 @Test void invalidCalculationIsNotSelectableAndLegacyConfirmationTracksBatchVersion() throws Exception {
  long invalid=f.db.queryForObject("insert into factory_costing_sheets(shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(10,'Invalid reference','MMK',1,7,now(),now()) returning id",Long.class);
  var incomplete=CostingCalculatorTest.input("clientItemId","incomplete","purchase",null);
  long invalidItem=f.db.queryForObject("insert into factory_costing_items(costing_sheet_id,client_item_id,display_order,inputs,snapshot) values(?,'incomplete',0,?::jsonb,'{\"ready\":false,\"errors\":[\"purchase required\"],\"values\":{}}') returning id",Long.class,invalid,json.writeValueAsString(incomplete));
  f.db.update("update factory_costing_sheets set status='FINALIZED',finalized_at=now(),version=1 where id=?",invalid);
  assertThat(service.selectable(f.auth,invalid,0,20).getTotalElements()).isZero();
  assertThatThrownBy(()->f.run(()->service.map(f.auth,"mapping-invalid-calculation",new Mapping(invalid,invalidItem,f.material,1L)))).hasMessageContaining("Valid complete costing");
  var draft=create("create-legacy-transition",request("TRIP-008",List.of(line(0,true),line(1,true))));
  long receipt=draft.path("items").get(0).path("id").asLong();
  f.run(()->f.service.confirm(f.auth,receipt,"confirm-through-existing-api",new RawMaterialDtos.Version(0L)));
  assertThat(service.get(f.auth,draft.path("id").asLong()).path("version").asLong()).isEqualTo(1);
  assertThatThrownBy(()->confirm(draft,"confirm-old-batch-version",1)).hasMessageContaining("changed");
  assertThat(f.balance()).isEqualByComparingTo("20");
 }
 @Test void crossShopMappingBatchAndAuthoritiesAreRejected() {
  var draft=create("create-tenant-batch",request("TRIP-007",List.of(line(0,true))));
  long foreignMaterial=f.db.queryForObject("insert into factory_raw_materials(shop_id,name,unit) values(20,'Other','KG') returning id",Long.class);
  assertThatThrownBy(()->f.run(()->service.map(f.auth,"mapping-foreign-material",new Mapping(sheet,items.getFirst(),foreignMaterial,1L)))).hasMessageContaining("not found");
  var staff=CostingServiceTest.auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN");assertThatThrownBy(()->service.get(staff,draft.path("id").asLong())).hasMessageContaining("USER account");
  var other=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");when(f.users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));when(f.shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  assertThatThrownBy(()->service.get(other,draft.path("id").asLong())).hasMessageContaining("not found");
  assertThatThrownBy(()->f.run(()->service.map(other,"mapping-foreign-source",new Mapping(sheet,items.getFirst(),foreignMaterial,1L)))).hasMessageContaining("not found");
 }
}
