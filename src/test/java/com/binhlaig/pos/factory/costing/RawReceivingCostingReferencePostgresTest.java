package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.rawmaterial.*;
import com.binhlaig.pos.factory.rawmaterial.RawMaterialDtos.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class RawReceivingCostingReferencePostgresTest {
 RawReceivingBatchPostgresTest batch;RawMaterialPostgresTest f;
 @BeforeEach void setup() throws Exception {batch=new RawReceivingBatchPostgresTest();batch.setup();f=batch.f;}
 @AfterEach void cleanup(){if(batch!=null)batch.cleanup();}
 Save linked(long sheet,long item,long material,String quantity,Long sourceVersion,Long version) {
  return new Save(material,"Aung Trading",new BigDecimal(quantity),new BigDecimal(quantity),new BigDecimal("1200.123456"),"MMK","ON-001",1L,1L,LocalDate.of(2026,10,22),null,null,"Actual delivery",version,sheet,item,sourceVersion);
 }
 Save request(String quantity,Long sourceVersion,Long version){return linked(batch.sheet,batch.items.getFirst(),f.material,quantity,sourceVersion,version);}
 JsonNode create(String key,Save r){return f.run(()->f.service.create(f.auth,key,r));}
 @Test void referenceReturnedAndOneOrFiveBagReceiptsUseAcceptedStockExactlyOnce() {
  for(String quantity:List.of("10.000","50.000")) {
   var r=request(quantity,1L,null);var draft=create("create-reference-"+quantity,r);long id=draft.path("id").asLong();
   assertThat(create("create-reference-"+quantity,r)).isEqualTo(draft);
   var ref=draft.path("costingReference");assertThat(ref.path("costingSheetId").asLong()).isEqualTo(batch.sheet);
   assertThat(ref.path("materialId").asLong()).isEqualTo(f.material);assertThat(ref.path("snapshot").path("referenceQuantity").decimalValue()).isEqualByComparingTo("20");
   assertThat(ref.path("snapshot").path("estimatedLoss").decimalValue()).isEqualByComparingTo("2");
   var input=CostingCalculatorTest.input("clientItemId","product-0","product","Onions 0","containers",2,"weightKg",20,"lossKg",2,"purchasePriceMode","container","purchase",100,"processing",30);
   assertThat(ref.path("snapshot").path("unitCost").decimalValue()).isEqualByComparingTo(new CostingCalculator().calculate(input).values().get("costPerUnit"));
   var done=f.confirm(id,"confirm-reference-"+quantity);assertThat(f.confirm(id,"confirm-reference-"+quantity)).isEqualTo(done);
   assertThat(f.service.get(f.auth,id)).isEqualTo(done);
   assertThatThrownBy(()->f.confirm(id,"another-confirm-"+quantity)).hasMessageContaining("Only draft");
  }
  assertThat(f.balance()).isEqualByComparingTo("60");assertThat(f.movements()).isEqualTo(2);
  var history=f.service.list(f.auth,"receivings",0,20,null,null,null,null,null,null,null);
  assertThat((JsonNode)history.getContent().getFirst().get("costingReference")).isNotNull();
  assertThat(f.db.queryForObject("select count(*) from factory_finished_balances",Long.class)).isZero();
  assertThat(f.db.queryForObject("select count(*) from factory_finished_movements",Long.class)).isZero();
 }
 @Test void incompleteMissingAndMismatchedReferencesRejectAtomically() throws Exception {
  assertThatThrownBy(()->create("create-partial-reference",linked(batch.sheet,batch.items.getFirst(),f.material,"10",null,null))).hasMessageContaining("supplied together");
  assertThatThrownBy(()->create("create-missing-reference",linked(999999,batch.items.getFirst(),f.material,"10",1L,null))).hasMessageContaining("not found");
  long other=batch.group(1,"Other group");
  assertThatThrownBy(()->create("create-wrong-sheet-item",linked(other,batch.items.getFirst(),f.material,"10",1L,null))).hasMessageContaining("not found");
  assertThatThrownBy(()->create("create-wrong-item",linked(batch.sheet,999999,f.material,"10",1L,null))).hasMessageContaining("not found");
  assertThat(f.db.queryForObject("select count(*) from factory_raw_receivings",Long.class)).isZero();assertThat(f.balance()).isZero();
 }
 @Test void draftAndInvalidCalculationCannotBeReferenced() throws Exception {
  long draft=f.db.queryForObject("insert into factory_costing_sheets(shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(10,'Draft','MMK',1,7,now(),now()) returning id",Long.class);
  assertThatThrownBy(()->create("create-draft-reference",linked(draft,batch.items.getFirst(),f.material,"10",0L,null))).hasMessageContaining("Finalized");
  var input=CostingCalculatorTest.input("purchase",null);
  long item=f.db.queryForObject("insert into factory_costing_items(costing_sheet_id,client_item_id,display_order,inputs,snapshot) values(?,'invalid',0,?::jsonb,'{\"ready\":false,\"errors\":[],\"values\":{}}') returning id",Long.class,draft,batch.json.writeValueAsString(input));
  f.db.update("update factory_costing_sheets set status='FINALIZED',finalized_at=now(),version=1 where id=?",draft);
  assertThatThrownBy(()->create("create-invalid-reference",linked(draft,item,f.material,"10",1L,null))).hasMessageContaining("Valid complete");
 }
 @Test void crossShopCostingAndMaterialsAreRejected() {
  long foreign=f.db.queryForObject("insert into factory_costing_sheets(shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at,status,finalized_at) values(20,'Foreign','MMK',1,7,now(),now(),'FINALIZED',now()) returning id",Long.class);
  assertThatThrownBy(()->create("create-foreign-reference",linked(foreign,batch.items.getFirst(),f.material,"10",0L,null))).hasMessageContaining("not found");
  long material=f.db.queryForObject("insert into factory_raw_materials(shop_id,name,unit) values(20,'Foreign','KG') returning id",Long.class);
  assertThatThrownBy(()->create("create-foreign-material",linked(batch.sheet,batch.items.getFirst(),material,"10",1L,null))).hasMessageContaining("not found");
  assertThat(f.movements()).isZero();
 }
 @Test void materialMappingIsExplicitAndUnitAndCurrencyMustMatch() {
  long other=((Number)f.run(()->f.service.saveMaterial(f.auth,null,new Material("Another bulk material",Unit.KG,true,null))).get("id")).longValue();
  assertThatThrownBy(()->create("create-other-mapping",linked(batch.sheet,batch.items.getFirst(),other,"10",1L,null))).hasMessageContaining("different immutable material mapping");
  long pcs=((Number)f.run(()->f.service.saveMaterial(f.auth,null,new Material("Pieces",Unit.PCS,true,null))).get("id")).longValue();
  assertThatThrownBy(()->create("create-wrong-unit",linked(batch.sheet,batch.items.getFirst(),pcs,"10",1L,null))).hasMessageContaining("unit");
  var r=request("10",1L,null);var wrong=new Save(r.materialId(),r.supplier(),r.expectedQuantity(),r.actualQuantity(),r.purchaseCostPerUnit(),"JPY",r.batch(),1L,1L,r.receivedDate(),null,null,null,null,r.costingSheetId(),r.costingItemId(),r.costingSourceVersion());
  assertThatThrownBy(()->create("create-wrong-currency",wrong)).hasMessageContaining("currency");
 }
 @Test void draftUpdatePreservesIdentityAndRefreshesStaleSourceVersion() {
  var draft=create("create-update-reference",request("10",1L,null));long id=draft.path("id").asLong();
  f.db.update("update factory_costing_sheets set version=2 where id=?",batch.sheet);
  assertThatThrownBy(()->f.confirm(id,"confirm-stale-reference")).hasMessageContaining("changed");
  assertThatThrownBy(()->f.run(()->f.service.update(f.auth,id,request("50",1L,0L)))).hasMessageContaining("changed");
  assertThat(f.service.get(f.auth,id).path("version").asLong()).isZero();
  var updated=f.run(()->f.service.update(f.auth,id,request("50",2L,0L)));assertThat(updated.path("version").asLong()).isEqualTo(1);
  assertThat(updated.path("costingReference").path("costingSourceVersion").asLong()).isEqualTo(2);
  assertThatThrownBy(()->f.run(()->f.service.update(f.auth,id,linked(batch.sheet,batch.items.get(1),f.material,"50",2L,1L)))).hasMessageContaining("identity is immutable");
  var done=f.run(()->f.service.confirm(f.auth,id,"confirm-refreshed-reference",new Version(1L)));
  assertThat(f.balance()).isEqualByComparingTo("50");
  assertThatThrownBy(()->f.db.update("update factory_raw_receiving_costing_references set snapshot='{}' where receiving_id=?",id)).hasMessageContaining("immutable");
  assertThat(f.service.get(f.auth,id)).isEqualTo(done);
 }
 @Test void cancelAndOmittedSourceOnUpdatePreserveReference() {
  var draft=create("create-cancel-reference",request("10",1L,null));long id=draft.path("id").asLong();
  var r=request("10",1L,0L);var legacy=new Save(r.materialId(),r.supplier(),r.expectedQuantity(),r.actualQuantity(),r.purchaseCostPerUnit(),r.currency(),r.batch(),1L,1L,r.receivedDate(),null,null,null,0L);
  var updated=f.run(()->f.service.update(f.auth,id,legacy));assertThat(updated.path("costingReference").path("costingItemId").asLong()).isEqualTo(r.costingItemId());
  var cancelled=f.run(()->f.service.cancel(f.auth,id,new Version(1L)));assertThat(cancelled.path("costingReference").isObject()).isTrue();
  assertThat(f.balance()).isZero();assertThat(f.movements()).isZero();assertThatThrownBy(()->f.confirm(id,"confirm-cancelled-reference")).hasMessageContaining("Only draft");
 }
 @Test void concurrentConfirmationsCannotDoublePost() throws Exception {
  long id=create("create-concurrent-reference",request("50",1L,null)).path("id").asLong();var gate=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
  try {var first=pool.submit(()->{gate.await();try{f.confirm(id,"confirm-reference-first");return true;}catch(Exception e){return false;}});var second=pool.submit(()->{gate.await();try{f.confirm(id,"confirm-reference-second");return true;}catch(Exception e){return false;}});gate.countDown();
   assertThat(first.get(15,TimeUnit.SECONDS)^second.get(15,TimeUnit.SECONDS)).isTrue();assertThat(f.balance()).isEqualByComparingTo("50");assertThat(f.movements()).isEqualTo(1);
  }finally{pool.shutdownNow();}
 }
 @Test void absentCostingFieldsPreserveLegacyIdempotencyPayloadAndAutomaticMapping() throws Exception {
  var legacy=f.request("60.000","LEGACY",null);var draft=create("create-legacy-idempotency",legacy);
  assertThat(batch.json.readTree(f.db.queryForObject("select payload::text from factory_raw_idempotency where operation='create' and key='create-legacy-idempotency'",String.class)).has("costingSheetId")).isFalse();
  f.db.update("update factory_raw_idempotency set response=response-'costingReference' where operation='create' and key='create-legacy-idempotency'");
  assertThat(create("create-legacy-idempotency",legacy).has("costingReference")).isFalse();
  long sheet=batch.group(1,"New unmapped source");long item=batch.items.getLast();
  var linked=create("create-map-on-save",linked(sheet,item,f.material,"10",1L,null));assertThat(linked.path("costingReference").path("mappingId").asLong()).isPositive();
  assertThat(draft.path("costingReference").isNull()).isTrue();
  assertThatThrownBy(()->create("create-legacy-idempotency",request("60.000",1L,null))).hasMessageContaining("different payload");
 }
}
