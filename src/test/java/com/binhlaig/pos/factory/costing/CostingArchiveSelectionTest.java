package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.factory.receiving.*;
import com.binhlaig.pos.factory.rawmaterial.RawCostingSourceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class CostingArchiveSelectionTest {
 @Test void newReceivingLookupAndCreationRejectArchivedItemAndSheet() {
  for(boolean archiveSheet:List.of(false,true)) {
   var db=mock(JdbcTemplate.class);var repo=mock(CostingRepository.class);
   var users=mock(UserRepository.class);var shops=mock(ShopRepository.class);
   when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
   when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).businessType("FACTORY").build()));
   var sheet=new CostingSheet();sheet.setId(1L);sheet.setShopId(10L);sheet.setStatus(CostingSheet.Status.FINALIZED);sheet.setVersion(0L);sheet.setArchived(archiveSheet);
   var item=new CostingItem();item.setId(2L);item.setSheet(sheet);item.setArchived(!archiveSheet);sheet.getItems().add(item);
   when(repo.findByIdAndShopId(1L,10L)).thenReturn(Optional.of(sheet));
   when(db.queryForList("select id from factory_costing_sheets where id=? and shop_id=? for share",1L,10L)).thenReturn(List.of(Map.of("id",1L)));
   var receiving=new ReceivingService(db,new ObjectMapper().findAndRegisterModules(),repo,users,shops);
   var auth=CostingServiceTest.auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
   assertThatThrownBy(()->receiving.lookup(auth,"FC-1-2")).hasMessageContaining("archived");
   var request=new ReceivingDtos.Save(1L,2L,0L,null,BigDecimal.TEN,null,"A",1L,1L,LocalDate.of(2026,10,28),null,null);
   assertThatThrownBy(()->receiving.create(auth,"archive-create-test",request)).hasMessageContaining("archived");
   sheet.setArchived(false);item.setArchived(false);
   var futureVersion=new ReceivingDtos.Save(1L,2L,1L,null,BigDecimal.TEN,null,"B",1L,1L,LocalDate.of(2026,10,28),null,null);
   assertThatThrownBy(()->receiving.create(auth,"archive-version-test",futureVersion)).hasMessageContaining("source changed");
   verify(db,never()).update(anyString(),any(Object[].class));
  }
 }
 @Test void rawReceivingSelectionRejectsArchivedSources() {
  for(boolean archiveSheet:List.of(false,true)) {
   var db=mock(JdbcTemplate.class);
   when(db.queryForList("select * from factory_costing_sheets where shop_id=? and id=? for share",10L,1L))
    .thenReturn(List.of(Map.of("status","FINALIZED","version",0L,"archived",archiveSheet)));
   when(db.queryForList("select id,client_item_id,inputs::text,snapshot::text,archived from factory_costing_items where costing_sheet_id=? and id=?",1L,2L))
    .thenReturn(List.of(Map.of("id",2L,"archived",!archiveSheet)));
   var sources=new RawCostingSourceService(db,new ObjectMapper(),new CostingCalculator());
   assertThatThrownBy(()->sources.source(10L,1L,2L,0L)).hasMessageContaining("archived");
   assertThatThrownBy(()->sources.source(10L,1L,2L,1L)).hasMessageContaining("source changed");
  }
 }
}
