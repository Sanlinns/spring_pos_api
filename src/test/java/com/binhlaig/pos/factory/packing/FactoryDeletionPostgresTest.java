package com.binhlaig.pos.factory.packing;

import com.binhlaig.pos.factory.deletion.*;
import com.binhlaig.pos.factory.costing.PhotoStorage;
import com.binhlaig.pos.factory.stock.FactoryStockService;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.admin.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="COSTING_TEST_URL",matches="jdbc:postgresql://.*")
class FactoryDeletionPostgresTest {
 PackingProductDeletePostgresTest f; FactoryDeletionService service; PhotoStorage photos;
 ObjectMapper json=new ObjectMapper();
 UsernamePasswordAuthenticationToken auth;
 @BeforeEach void setup(){
  f=new PackingProductDeletePostgresTest();f.setup();
  var users=mock(UserRepository.class);var shops=mock(ShopRepository.class);photos=mock(PhotoStorage.class);
  when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
  when(users.findById(8L)).thenReturn(Optional.of(User.builder().id(8L).shopId(20L).role(Role.ADMIN).build()));
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").build()));
  when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
  service=new FactoryDeletionService(f.db,json,users,shops,photos);
  auth=auth(7,10);
 }
 UsernamePasswordAuthenticationToken auth(long actor,long shop){return new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,actor,shop,UUID.randomUUID()),null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));}
 @AfterEach void cleanup(){if(f!=null)f.cleanup();}
 JsonNode preview(String module,long id){return f.tx.execute(t->service.preview(auth,module,id,Map.of()));}
 FactoryDeletionService.DeleteRequest request(long version){return new FactoryDeletionService.DeleteRequest(version,UUID.randomUUID(),"Unused record",null);}
 JsonNode delete(String module,long id,long version){return delete(module,id,request(version));}
 JsonNode delete(String module,long id,FactoryDeletionService.DeleteRequest r){return f.tx.execute(t->service.delete(auth,module,id,r));}
 void emptyWarehouse(){f.db.execute("insert into factory_warehouses(id,shop_id,name) values(2,10,'Empty');insert into factory_locations(id,shop_id,warehouse_id,name) values(2,10,2,'Empty shelf')");}
 void emptyCosting(){f.db.execute("insert into factory_costing_sheets(id,shop_id,title,currency_code,calculation_version,created_by_account_id,created_at,updated_at) values(2,10,'Unused','MMK',1,7,now(),now());insert into factory_costing_items(id,costing_sheet_id,client_item_id,display_order,inputs) values(2,2,'two',0,'{}')");}
 void receipt(boolean confirmed){
  f.db.execute("""
   insert into factory_receivings(id,shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,batch,warehouse_id,location_id,received_date,created_by,updated_by)
   values(2,10,1,1,0,'{}','FC-1-1',10,10,1,'MMK','pack','FIN',1,1,current_date,7,7)
  """);
  if(confirmed)f.db.execute("update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=7,version=1 where id=2;insert into factory_finished_movements(shop_id,receiving_id,quantity,created_by) values(10,2,10,7);insert into factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity) values(10,1,1,0,1,1,'FIN','MMK','pack',10)");
 }
 JsonNode packingKey(){return json.valueToTree(f.request());}
 FactoryDeletionService.ArchiveRequest archiveRequest(long version){return new FactoryDeletionService.ArchiveRequest(version,packingKey(),"Retained business history");}
 JsonNode archive(long version,boolean want){return f.tx.execute(t->service.archive(auth,1,archiveRequest(version),want));}
 @Test void warehousePreviewDeleteAuditAndExactRetry(){
  emptyWarehouse();var before=preview("warehouses",2);assertThat(before.path("allowed").asBoolean()).isTrue();assertThat(before.path("records").path("factory_locations").get(0).asLong()).isEqualTo(2);
  var r=request(before.path("version").asLong());var deleted=delete("warehouses",2,r);assertThat(deleted.path("deleted").asBoolean()).isTrue();assertThat(delete("warehouses",2,r)).isEqualTo(deleted);
  assertThat(f.db.queryForObject("select count(*) from factory_warehouses where id=2",Long.class)).isZero();assertThat(f.count("factory_deletion_audit")).isEqualTo(1);
  assertThatThrownBy(()->delete("warehouses",2,new FactoryDeletionService.DeleteRequest(r.version(),r.requestId(),"Different",null))).hasMessageContaining("IDEMPOTENCY_CONFLICT");
 }
 @Test void warehouseHistoryBlocksPreviewAndDelete(){assertThat(preview("warehouses",1).path("code").asText()).isEqualTo("WAREHOUSE_REFERENCED");assertThatThrownBy(()->delete("warehouses",1,1)).hasMessageContaining("WAREHOUSE_REFERENCED");assertThat(f.count("factory_deletion_audit")).isZero();}
 @Test void childChangesInvalidateWarehousePreview(){emptyWarehouse();long v=preview("warehouses",2).path("version").asLong();f.db.execute("update factory_locations set name='Changed' where id=2");assertThatThrownBy(()->delete("warehouses",2,v)).hasMessageContaining("STALE_VERSION");}
 @Test void locationDeletionPreservesWarehouse(){emptyWarehouse();assertThat(delete("locations",2,0).path("deleted").asBoolean()).isTrue();assertThat(f.db.queryForObject("select count(*) from factory_warehouses where id=2",Long.class)).isEqualTo(1);}
 @Test void draftReceiptDeletedWithoutInventoryChange(){receipt(false);assertThat(preview("receivings",2).path("inventory").isEmpty()).isTrue();delete("receivings",2,0);assertThat(f.count("factory_receivings")).isEqualTo(1);assertThat(f.db.queryForObject("select quantity from factory_bulk_balances",BigDecimal.class)).isEqualByComparingTo("90");}
 @Test void confirmedFinishedReceiptReversesOnlyItsUnusedStock(){receipt(true);var p=preview("receivings",2);assertThat(p.path("allowed").asBoolean()).isTrue();assertThat(p.path("inventory").get(0).path("delta").decimalValue()).isEqualByComparingTo("-10");delete("receivings",2,1);assertThat(f.count("factory_finished_movements")).isZero();assertThat(f.count("factory_productions")).isEqualTo(1);assertThat(f.db.queryForObject("select quantity from factory_finished_balances",BigDecimal.class)).isEqualByComparingTo("10");}
 @Test void bulkReceiptBlockedByProductionThenSafelyRemovedAfterReversal(){assertThat(preview("receivings",1).path("code").asText()).isEqualTo("RECEIVING_REFERENCED");delete("productions",1,1);var p=preview("receivings",1);assertThat(p.path("allowed").asBoolean()).isTrue();delete("receivings",1,0);assertThat(f.count("factory_bulk_balances")).isZero();assertThat(f.count("factory_bulk_movements")).isZero();assertThat(f.count("factory_bulk_receipt_details")).isZero();}
 @Test void inconsistentReceiptStockDoesNotDeleteOrAudit(){receipt(true);f.db.execute("update factory_finished_balances set quantity=9 where batch='FIN'");assertThat(preview("receivings",2).path("code").asText()).isEqualTo("STOCK_CONFLICT");assertThatThrownBy(()->delete("receivings",2,1)).hasMessageContaining("STOCK_CONFLICT");assertThat(f.count("factory_deletion_audit")).isZero();assertThat(f.count("factory_finished_movements")).isEqualTo(1);}
 @Test void receiptSaleMappingBlocksDeletion(){receipt(true);f.db.execute("insert into products values(2,10);insert into factory_pos_mappings(shop_id,product_id,receiving_id,stock_units_per_sale,pos_unit) values(10,2,2,1,'pack')");assertThat(preview("receivings",2).path("code").asText()).isEqualTo("RECEIVING_REFERENCED");assertThatThrownBy(()->delete("receivings",2,1)).hasMessageContaining("RECEIVING_REFERENCED");}
 @Test void costingSheetAndItemDeleteOnlyUnusedRecords() throws Exception {
  emptyCosting();f.db.execute("update factory_costing_items set original_image_storage_key='deleted-file' where id=2");
  assertThat(preview("costing-items",2).path("allowed").asBoolean()).isTrue();var result=delete("costing-items",2,0);assertThat(result.has("cleanupPhotoKeys")).isFalse();verify(photos).delete("deleted-file");
  assertThat(preview("costings",2).path("version").asLong()).isEqualTo(1);delete("costings",2,1);assertThat(f.count("factory_costing_sheets")).isEqualTo(1);assertThat(f.count("factory_deletion_audit")).isEqualTo(2);
 }
 @Test void usedCostingAndHistoricalFinancialSnapshotsCannotBeDeleted(){assertThat(preview("costings",1).path("code").asText()).isEqualTo("COSTING_REFERENCED");delete("productions",1,1);delete("receivings",1,0);assertThat(preview("costings",1).path("code").asText()).isEqualTo("COSTING_REFERENCED");assertThatThrownBy(()->delete("costing-items",1,0)).hasMessageContaining("COSTING_REFERENCED");}
 @Test void previewIsReadOnlyAndDeleteRepeatsValidation(){var before=f.count("factory_deletion_audit");assertThat(preview("productions",1).path("allowed").asBoolean()).isTrue();assertThat(f.count("factory_deletion_audit")).isEqualTo(before);f.order("CANCELLED");assertThatThrownBy(()->delete("productions",1,1)).hasMessageContaining("PACKING_PRODUCT_REFERENCED");f.intact();}
 @Test void partialProductionDeletionPreservesOtherRunsOnSharedKey(){f.production(2,"FG");f.db.execute("update factory_finished_balances set quantity=20;update factory_bulk_balances set quantity=80");var p=preview("productions",1);assertThat(p.path("inventory").path("finishedAfter").asInt()).isEqualTo(10);delete("productions",1,1);assertThat(f.count("factory_productions")).isEqualTo(1);assertThat(f.db.queryForObject("select quantity from factory_finished_balances",BigDecimal.class)).isEqualByComparingTo("10");assertThat(f.db.queryForObject("select quantity from factory_bulk_balances",BigDecimal.class)).isEqualByComparingTo("90");assertThat(f.db.queryForObject("select production_id from factory_production_outputs",Long.class)).isEqualTo(2);}
 @Test void crossTenantCannotPreviewDeleteOrArchive(){auth=auth(8,20);assertThatThrownBy(()->preview("receivings",1)).hasMessageContaining("RECORD_NOT_FOUND");assertThatThrownBy(()->delete("productions",1,1)).hasMessageContaining("RECORD_NOT_FOUND");assertThatThrownBy(()->archive(0,true)).hasMessageContaining("RECORD_NOT_FOUND");f.intact();}
 @Test void receiptFailureRollsBackMovementsStockAuditAndRetry(){receipt(true);f.db.execute("create function deletion_failure() returns trigger language plpgsql as $$ begin raise exception 'simulated failure'; end $$;create trigger deletion_failure before delete on factory_receivings for each row execute function deletion_failure()");assertThatThrownBy(()->delete("receivings",2,1)).hasMessageContaining("simulated failure");assertThat(f.count("factory_finished_movements")).isEqualTo(1);assertThat(f.count("factory_deletion_audit")).isZero();assertThat(f.count("factory_deletion_scope")).isZero();assertThat(f.count("factory_deletion_retries")).isZero();assertThat(f.db.queryForObject("select quantity from factory_finished_balances where batch='FIN'",BigDecimal.class)).isEqualByComparingTo("10");}
 @Test void immutableGuardsAndAuditRemainProtected(){for(String t:List.of("factory_receivings","factory_bulk_receipt_details","factory_bulk_movements","factory_production_outputs"))assertThatThrownBy(()->f.db.execute("delete from "+t)).hasMessageContaining("immutable");delete("productions",1,1);for(String sql:List.of("delete from factory_deletion_audit","update factory_deletion_audit set reason='forged'","truncate factory_deletion_audit"))assertThatThrownBy(()->f.db.execute(sql)).hasMessageContaining("immutable");}
 @Test void archivedSoldProductDisappearsFromActiveListsWithoutStockChanges(){f.mapping();f.tx.execute(t->new FactoryStockService(f.db).sell(com.binhlaig.pos.modules.product.Product.builder().id(1L).shopId(10L).build(),BigDecimal.ONE,"archive-sale"));var result=archive(0,true);assertThat(result.path("archiveVersion").asLong()).isEqualTo(1);assertThat(archive(0,true).path("archiveVersion").asLong()).isEqualTo(1);assertThat(f.count("factory_packing_stock")).isZero();assertThat(f.count("factory_packing_stock_all")).isEqualTo(1);assertThat(f.service.lookup(null,"FC-1-1").toString()).doesNotContain("PRODUCT");assertThat(((List<?>)service.archives(auth))).hasSize(1);assertThatThrownBy(()->delete("productions",1,1)).hasMessageContaining("PACKING_PRODUCT_SOLD");archive(1,false);assertThat(f.count("factory_packing_stock")).isEqualTo(1);assertThat(f.count("factory_sale_movements")).isEqualTo(1);assertThat(f.db.queryForObject("select quantity from factory_finished_balances",BigDecimal.class)).isEqualByComparingTo("9");}
 @Test void archiveRejectsStaleVersion(){archive(0,true);assertThatThrownBy(()->archive(3,false)).hasMessageContaining("STALE_VERSION");assertThat(f.count("factory_packing_stock")).isZero();}
 @Test void archivedProductStillResolvesExistingOrdersButNotNewSelections(){var product=(JsonNode)((List<?>)((Map<?,?>)f.service.products(null,"",null,null,null,null,0,50)).get("content")).getFirst();archive(0,true);assertThat(f.service.resolve(10,product).path("costingItemId").asLong()).isEqualTo(1);assertThatThrownBy(()->f.service.resolve(10,product,false)).hasMessage("STOCK_UNAVAILABLE");}
 @Test void packingPreviewAndDeleteReuseV53AndKeepRetryResponse(){Map<String,String> fields=Map.of("costingSheetId","1","sourceVersion","0","warehouseId","1","locationId","1","batch","FG");JsonNode p=f.tx.execute(t->service.preview(auth,"packing-products",1,fields));assertThat(p.path("allowed").asBoolean()).isTrue();var r=new FactoryDeletionService.DeleteRequest(0L,UUID.randomUUID(),"Unused",p.path("identity"));var result=delete("packing-products",1,r);assertThat(result.path("deleted").asBoolean()).isTrue();assertThat(delete("packing-products",1,r)).isEqualTo(result);assertThat(f.count("factory_packing_product_deletions")).isEqualTo(1);}
 @Test void concurrentSameRequestHasOneAuditAndIdenticalCommittedResponses() throws Exception {emptyWarehouse();var r=request(1);var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);try{Callable<JsonNode> task=()->{gate.await();return delete("warehouses",2,r);};var a=pool.submit(task);var b=pool.submit(task);gate.countDown();assertThat(a.get(15,TimeUnit.SECONDS)).isEqualTo(b.get(15,TimeUnit.SECONDS));assertThat(f.count("factory_deletion_audit")).isEqualTo(1);}finally{pool.shutdownNow();}}
 @Test void archiveCleanupDoesNotHideFutureProductsOnReusedStockKey(){archive(0,true);delete("productions",1,1);assertThat(f.count("factory_packing_product_archives")).isZero();assertThat(f.db.queryForObject("select count(*) from factory_deletion_audit where operation='ARCHIVE'",Long.class)).isEqualTo(1);}
 @Test void unusedDraftProductionDeletesWithoutInventoryReversal(){
  f.db.execute("""
   insert into factory_productions(id,shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,source_batch,source_receiving_id,snapshot,barcode,bulk_package_count,consumed_base_quantity,expected_output_quantity,output_package_base_quantity,output_batch,production_date,currency,sale_unit,created_by,updated_by)
   select 2,shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,normalized_batch,id,snapshot,barcode,1,10,10,1,'DRAFT-FG',current_date,'MMK','pack',7,7 from factory_receivings where id=1
  """);
  assertThat(preview("productions",2).path("inventory").isEmpty()).isTrue();delete("productions",2,0);f.intact();
 }
 @Test void rawReceivingHistoryProtectsAnOtherwiseEmptyWarehouse(){emptyWarehouse();f.db.execute("insert into factory_raw_materials(id,shop_id,name,unit) values(1,10,'Raw','KG');insert into factory_raw_receivings(shop_id,material_id,unit,supplier,expected_quantity,actual_quantity,purchase_cost_per_unit,currency,batch,warehouse_id,location_id,received_date,created_by,updated_by) values(10,1,'KG','Supplier',1,1,1,'MMK','RAW',2,2,current_date,7,7)");assertThat(preview("warehouses",2).path("code").asText()).isEqualTo("WAREHOUSE_REFERENCED");assertThatThrownBy(()->delete("locations",2,0)).hasMessageContaining("WAREHOUSE_REFERENCED");}
 @Test void financialReceivingBatchProtectsCosting(){emptyCosting();f.db.execute("insert into factory_raw_receiving_batches(shop_id,sheet_id,trip_reference,shared_trip_expense,currency,created_by) values(10,2,'FINANCIAL-TRIP',5,'MMK',7)");assertThat(preview("costings",2).path("code").asText()).isEqualTo("COSTING_REFERENCED");assertThatThrownBy(()->delete("costing-items",2,0)).hasMessageContaining("COSTING_REFERENCED");}
 @Test void finalizedButNeverUsedCostingCanBeDeletedWithAudit(){emptyCosting();f.db.execute("update factory_costing_sheets set status='FINALIZED',finalized_at=now() where id=2");assertThat(preview("costings",2).path("allowed").asBoolean()).isTrue();delete("costings",2,0);assertThat(f.count("factory_costing_items")).isEqualTo(1);assertThat(f.db.queryForObject("select snapshot->'sheet'->>'status' from factory_deletion_audit",String.class)).isEqualTo("FINALIZED");}
 @Test void ordinaryCostingAndWarehouseDeletesRequireExactAudit(){emptyCosting();emptyWarehouse();for(String sql:List.of("delete from factory_costing_items where id=2","delete from factory_costing_sheets where id=2","delete from factory_locations where id=2","delete from factory_warehouses where id=2"))assertThatThrownBy(()->f.db.execute(sql)).hasMessageContaining("matching deletion audit");
  f.tx.execute(t->{f.db.queryForObject("select factory_audit_costing_delete(10,7,2,null)",Long.class);f.db.execute("delete from factory_costing_items where costing_sheet_id=2;delete from factory_costing_sheets where id=2");return true;});assertThat(f.count("factory_deletion_audit")).isEqualTo(1);
 }
 @Test void restrictedRuntimeCannotForgeDeletionScopeAuditOrRetry(){emptyWarehouse();String role=f.schema+"_runtime";f.db.execute("create role "+role+" nologin");f.runtimeRole=true;f.db.execute("grant usage on schema "+f.schema+" to "+role);f.db.execute("grant execute on function factory_execute_delete(bigint,bigint,text,bigint,bigint,jsonb,text,uuid) to "+role);
  for(String table:List.of("factory_deletion_scope","factory_deletion_audit","factory_deletion_retries"))assertThatThrownBy(()->f.tx.execute(t->{f.db.execute("set local role "+role);f.db.execute("insert into "+table+" default values");return true;})).rootCause().hasMessageContaining("permission denied");
  f.tx.execute(t->{f.db.execute("set local role "+role);return service.delete(auth,"warehouses",2,request(1));});assertThat(f.count("factory_deletion_audit")).isEqualTo(1);
 }
 @Test void archivedProductRemainsConfirmableOnAnExistingDraftOrder(){
  f.order("DRAFT");var line=((com.fasterxml.jackson.databind.node.ObjectNode)((List<?>)((Map<?,?>)f.service.products(null,"",null,null,null,null,0,50)).get("content")).getFirst()).deepCopy();line.put("quantity","2");
  f.db.update("update factory_orders set document=jsonb_build_object('buyerId','00000000-0000-0000-0000-000000000001','lines',jsonb_build_array(?::jsonb))",line.toString());
  archive(0,true);f.tx.execute(t->f.service.transition(null,UUID.fromString("00000000-0000-0000-0000-000000000002"),"confirm","archive-confirm",json.createObjectNode().put("version",0)));
  assertThat(f.db.queryForObject("select reserved_quantity from factory_finished_balances",BigDecimal.class)).isEqualByComparingTo("2");assertThat(f.count("factory_packing_stock")).isZero();
 }
 @Test void dispatchedProductCanBeArchivedButNeverPermanentlyDeleted(){
  f.confirmedDispatchHistoryIsRetained();archive(0,true);assertThat(f.count("factory_packing_stock")).isZero();
  assertThat(preview("productions",1).path("code").asText()).isEqualTo("PACKING_PRODUCT_DISPATCHED");assertThatThrownBy(()->delete("productions",1,1)).hasMessageContaining("PACKING_PRODUCT_DISPATCHED");assertThat(f.count("factory_dispatch_movements")).isEqualTo(1);
 }
 @Test void concurrentDistinctRequestsHaveOnlyOneWinner() throws Exception {emptyWarehouse();var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);try{Callable<Boolean> task=()->{gate.await();try{delete("warehouses",2,1);return true;}catch(FactoryDeletionService.Failure failure){assertThat(failure.code).isEqualTo("RECORD_NOT_FOUND");return false;}};var a=pool.submit(task);var b=pool.submit(task);gate.countDown();assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);assertThat(f.count("factory_deletion_audit")).isEqualTo(1);}finally{pool.shutdownNow();}}
 @Test void failedDeferredCommitRollsBackDeletionAuditAndRetry(){emptyWarehouse();f.db.execute("create function deferred_delete_failure() returns trigger language plpgsql as $$ begin raise exception 'simulated commit failure'; end $$;create constraint trigger deferred_delete_failure after insert on factory_deletion_audit deferrable initially deferred for each row execute function deferred_delete_failure()");assertThatThrownBy(()->delete("warehouses",2,1)).rootCause().hasMessageContaining("simulated commit failure");assertThat(f.count("factory_deletion_audit")).isZero();assertThat(f.count("factory_deletion_retries")).isZero();assertThat(f.db.queryForObject("select count(*) from factory_warehouses where id=2",Long.class)).isEqualTo(1);}
 @Test void productListProductionMetadataIsAcceptedButUnknownFieldsAreNotAudited(){var key=(com.fasterxml.jackson.databind.node.ObjectNode)packingKey();key.put("untrustedField","must-not-be-audited");((com.fasterxml.jackson.databind.node.ObjectNode)key.path("productions").get(0)).put("number","FP-000000000001");f.tx.execute(t->service.archive(auth,1,new FactoryDeletionService.ArchiveRequest(0L,key,"History"),true));assertThat(f.db.queryForObject("select snapshot::text from factory_deletion_audit where operation='ARCHIVE'",String.class)).doesNotContain("must-not-be-audited");}
}
