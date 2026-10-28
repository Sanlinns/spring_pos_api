package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.admin.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.binhlaig.pos.common.GlobalExceptionHandler;
import java.util.*;
import java.io.IOException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.binhlaig.pos.factory.costing.CostingDtos.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CostingServiceTest {
    CostingRepository repo; UserRepository users; ShopRepository shops; PhotoStorage photos;
    CostingService service; CostingSheet sheet; Shop shop; Authentication auth;
    static Authentication auth(AccountPrincipal.AccountType type, long shop, String role) {
        return new UsernamePasswordAuthenticationToken(new AccountPrincipal(type,7L,shop,UUID.randomUUID()),null,List.of(new SimpleGrantedAuthority(role)));
    }
    @BeforeEach void setup() {
        repo=mock(CostingRepository.class); users=mock(UserRepository.class); shops=mock(ShopRepository.class); photos=mock(PhotoStorage.class);
        service=new CostingService(repo,users,shops,new CostingCalculator(),photos);
        shop=Shop.builder().id(10L).businessType("FACTORY").region(ShopRegion.MYANMAR).build();
        when(shops.findById(10L)).thenReturn(Optional.of(shop));
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(10L).role(Role.ADMIN).build()));
        auth=auth(AccountPrincipal.AccountType.USER,10,"ROLE_ADMIN");
        sheet=new CostingSheet(); sheet.setId(1L); sheet.setShopId(10L); sheet.setCreatedByAccountId(7L);
        sheet.setCurrencyCode("MMK"); sheet.setTitle("Draft"); sheet.setVersion(0L);
        CostingItem item=new CostingItem(); item.setId(2L); item.setSheet(sheet); item.setClientItemId("local-1");
        item.setInputs(CostingCalculatorTest.input()); sheet.getItems().add(item);
        when(repo.findByIdAndShopId(1L,10L)).thenReturn(Optional.of(sheet));
        when(repo.saveAndFlush(any())).thenAnswer(inv -> { CostingSheet s=inv.getArgument(0); s.setId(1L); s.setVersion(0L); return s; });
    }
    @AfterEach void clearSync() { if(TransactionSynchronizationManager.isSynchronizationActive())TransactionSynchronizationManager.clearSynchronization(); }
    @Test void incompleteDraftSaveButCannotFinalizeAndCurrencyIsPreserved() {
        var incomplete=CostingCalculatorTest.input("purchase",null);
        Sheet saved=service.create(auth,new Save("New",null,List.of(incomplete)));
        assertThat(saved.currencyCode()).isEqualTo("MMK"); assertThat(saved.items().getFirst().calculation().ready()).isFalse();
        assertThat(saved.totals().packedCost()).isNull();
        sheet.getItems().getFirst().setInputs(incomplete);
        assertThatThrownBy(() -> service.finalizeSheet(auth,1L,0L)).hasMessageContaining("Incomplete item");
        shop.setRegion(ShopRegion.JAPAN);
        assertThat(service.get(auth,1L).currencyCode()).isEqualTo("MMK");
        assertThat(service.create(auth,new Save("Japan",null,List.of())).currencyCode()).isEqualTo("JPY");
    }
    @Test void finalizationSnapshotsAndReadonlyAndRepeatedFinalization() {
        var finalized=service.finalizeSheet(auth,1L,0L);
        assertThat(finalized.status()).isEqualTo(CostingSheet.Status.FINALIZED);
        assertThat(sheet.getItems().getFirst().getSnapshot()).isNotNull();
        assertThat(service.finalizeSheet(auth,1L,0L)).isEqualTo(finalized);
        assertThatThrownBy(() -> service.update(auth,1L,new Save("changed",0L,List.of()))).hasMessageContaining("409");
        assertThatThrownBy(() -> service.deleteImage(auth,1L,2L,Slot.ORIGINAL,0L)).hasMessageContaining("409");
        assertThatThrownBy(() -> service.upload(auth,1L,2L,Slot.ORIGINAL,0L,new MockMultipartFile("file",new byte[]{1}))).hasMessageContaining("409");
        var copied=service.copy(auth,1L,0L); assertThat(copied.status()).isEqualTo(CostingSheet.Status.DRAFT);
        assertThat(copied.currencyCode()).isEqualTo("MMK");
    }
    @Test void scopeEverySheetItemAndImageOperation() throws Exception {
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));
        when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
        var other=auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");
        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable call : List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                ()->service.get(other,1L),()->service.update(other,1L,new Save("x",0L,List.of())),
                ()->service.delete(other,1L,0L),()->service.deleteItem(other,1L,2L,0L),()->service.finalizeSheet(other,1L,0L),()->service.copy(other,1L,0L),
                ()->service.image(other,1L,2L,Slot.ORIGINAL),()->service.upload(other,1L,2L,Slot.ORIGINAL,0L,new MockMultipartFile("file",new byte[]{1})),
                ()->service.deleteImage(other,1L,2L,Slot.PACKAGED,0L)))
            assertThatThrownBy(call).hasMessageContaining("404");
        verifyNoInteractions(photos);
    }
    @Test void missingAndDisallowedAccounts() {
        assertThatThrownBy(()->service.get(null,1L)).hasMessageContaining("401");
        assertThatThrownBy(()->service.get(auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN"),1L)).hasMessageContaining("403");
        assertThatThrownBy(()->service.get(auth(AccountPrincipal.AccountType.USER,10,"ROLE_CASHIER"),1L)).hasMessageContaining("403");
        shop.setBusinessType("RESTAURANT"); assertThatThrownBy(()->service.get(auth,1L)).hasMessageContaining("403");
    }
    @Test void stableClientIdsPreservePhotosAndOrderAndRejectDuplicates() {
        CostingItem original=sheet.getItems().getFirst(); original.setOriginalImageStorageKey("old.jpg");
        service.update(auth,1L,new Save("edit",0L,List.of(CostingCalculatorTest.input("clientItemId","new"),CostingCalculatorTest.input("product","Updated"))));
        assertThat(original.getId()).isEqualTo(2L); assertThat(original.getDisplayOrder()).isEqualTo(1);
        assertThat(original.getOriginalImageStorageKey()).isEqualTo("old.jpg");
        assertThat(sheet.getItems()).hasSize(2);
        assertThatThrownBy(()->service.update(auth,1L,new Save("x",0L,List.of(CostingCalculatorTest.input(),CostingCalculatorTest.input())))).hasMessageContaining("Duplicate");
    }
    @Test void staleVersionsAndForeignItemFailBeforeStorage() {
        assertThatThrownBy(()->service.update(auth,1L,new Save("x",1L,List.of()))).hasMessageContaining("409");
        assertThatThrownBy(()->service.upload(auth,1L,2L,Slot.ORIGINAL,1L,new MockMultipartFile("file",new byte[]{1}))).hasMessageContaining("409");
        assertThatThrownBy(()->service.deleteImage(auth,1L,2L,Slot.ORIGINAL,1L)).hasMessageContaining("409");
        assertThatThrownBy(()->service.image(auth,1L,999L,Slot.ORIGINAL)).hasMessageContaining("404");
        assertThatThrownBy(()->service.upload(auth,1L,999L,Slot.ORIGINAL,0L,new MockMultipartFile("file",new byte[]{1}))).hasMessageContaining("404");
        verifyNoInteractions(photos);
    }
    @Test void failedReplacementRollsBackNewFileAndRetainsOldFileUntilCommit() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        var item=sheet.getItems().getFirst(); item.setOriginalImageStorageKey("old.jpg");
        var file=new MockMultipartFile("file",new byte[]{1});
        when(photos.write(file)).thenReturn(new PhotoStorage.Stored("new.jpg",new PhotoStorage.Metadata("image/jpeg",1,1,1)));
        doThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(CostingSheet.class,1L)).when(repo).flush();
        assertThatThrownBy(()->service.upload(auth,1L,2L,Slot.ORIGINAL,0L,file)).isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        for(var sync:TransactionSynchronizationManager.getSynchronizations())sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(photos).delete("new.jpg"); verify(photos,never()).delete("old.jpg");
    }
    @Test void successfulReplacementAndDeletionOnlyRemoveOldFilesAfterCommit() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        sheet.getItems().getFirst().setPackagedImageStorageKey("old.jpg");
        var before=sheet.getUpdatedAt(); service.deleteImage(auth,1L,2L,Slot.PACKAGED,0L);
        assertThat(sheet.getUpdatedAt()).isAfterOrEqualTo(before); verifyNoInteractions(photos);
        for(var sync:TransactionSynchronizationManager.getSynchronizations())sync.afterCommit();
        verify(photos).delete("old.jpg");
    }
    @Test void combinedMarginUsesRevenueAndCostRatherThanItemAverage() {
        var first=sheet.getItems().getFirst(); first.setInputs(CostingCalculatorTest.input("sellingPrice",0));
        var second=new CostingItem(); second.setId(3L); second.setClientItemId("b"); second.setInputs(CostingCalculatorTest.input("clientItemId","b","sellingPrice",100000));
        sheet.getItems().add(second); var totals=service.get(auth,1L).totals();
        assertThat(totals.includedItems()).isEqualTo(2);
        var expected=totals.profit().divide(totals.revenue(),CostingCalculator.MC).multiply(new java.math.BigDecimal("100"));
        assertThat(totals.combinedMargin()).isEqualByComparingTo(expected);
    }
    @Test void apiRejectsInvalidEnumsAndMalformedNumbersAndReturnsOwnershipFreeResponse() throws Exception {
        MockMvc mvc=MockMvcBuilders.standaloneSetup(new CostingController(service))
                .setControllerAdvice(new CostingExceptionHandler(),new GlobalExceptionHandler()).build();
        mvc.perform(post("/api/factory/costings").principal(auth).contentType("application/json")
                .content("{\"title\":\"x\",\"shopId\":999,\"createdByAccountId\":999,\"items\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.currencyCode").value("MMK")).andExpect(jsonPath("$.shopId").doesNotExist());
        for(String field:List.of("\"productType\":\"WRONG\"","\"purchase\":\"oops\""))
            mvc.perform(post("/api/factory/costings").principal(auth).contentType("application/json")
                    .content("{\"title\":\"x\",\"items\":[{"+field+"}]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
    }
    private MockMvc deletionApi() {
        return MockMvcBuilders.standaloneSetup(new CostingController(service))
                .setControllerAdvice(new CostingExceptionHandler(),new GlobalExceptionHandler()).build();
    }
    @Test void referencedDeleteHasSpecificCodeAndDoesNotMutateOrRegisterPhotoCleanup() throws Exception {
        when(repo.referenced(10L,1L,2L)).thenReturn(true);
        when(repo.referenced(10L,1L,null)).thenReturn(true);
        sheet.getItems().getFirst().setOriginalImageStorageKey("history.jpg");
        for(String path:List.of("/api/factory/costings/1/items/2", "/api/factory/costings/1"))
            deletionApi().perform(delete(path+"?version=0").principal(auth)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("COSTING_REFERENCED"))
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("archive")));
        assertThat(sheet.getItems()).hasSize(1);verify(repo,never()).flush();verify(repo,never()).delete(any());
        verifyNoInteractions(photos);
    }
    @Test void failedForeignKeyFlushLeavesImmediatelyAndDoesNotDeletePhotos() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        sheet.getItems().getFirst().setOriginalImageStorageKey("history.jpg");
        doThrow(new org.springframework.dao.DataIntegrityViolationException("private SQL",
                new java.sql.SQLException("private constraint", "23503"))).when(repo).flush();
        deletionApi().perform(delete("/api/factory/costings/1/items/2?version=0").principal(auth))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COSTING_REFERENCED"));
        for(var sync:TransactionSynchronizationManager.getSynchronizations())sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verifyNoInteractions(photos);verify(repo,times(1)).flush();
    }
    @Test void explicitArchiveOfFinalizedItemPreservesSnapshotPhotosAndHistoricalAccess() throws Exception {
        service.finalizeSheet(auth,1L,0L);
        var item=sheet.getItems().getFirst();var snapshot=item.getSnapshot();
        item.setOriginalImageStorageKey("history.jpg");
        deletionApi().perform(post("/api/factory/costings/1/items/2/archive").principal(auth)
                .contentType("application/json").content("{\"version\":0,\"archivedByAccountId\":999}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.status").value("FINALIZED"));
        assertThat(item.isArchived()).isTrue();assertThat(item.getArchivedAt()).isNotNull();assertThat(item.getArchivedByAccountId()).isEqualTo(7L);
        assertThat(item.getSnapshot()).isSameAs(snapshot);assertThat(item.getOriginalImageStorageKey()).isEqualTo("history.jpg");
        assertThat(service.get(auth,1L,true).items()).hasSize(1);
        verify(repo).recordArchiveVersion(10L,1L,0L);verifyNoInteractions(photos);
        assertThatThrownBy(()->service.update(auth,1L,new Save("edit",0L,List.of()))).hasMessageContaining("409");
    }
    @Test void sheetArchiveIsVersionedAndFinalizedBusinessFieldsStayReadonly() throws Exception {
        service.finalizeSheet(auth,1L,0L);
        var before=sheet.getItems().getFirst().getSnapshot();
        MockMvc mvc=deletionApi();
        mvc.perform(post("/api/factory/costings/1/archive").principal(auth).contentType("application/json").content("{\"version\":1}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/factory/costings/1/archive").principal(auth).contentType("application/json").content("{\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.archived").value(true))
                .andExpect(jsonPath("$.archivedByAccountId").value(7)).andExpect(jsonPath("$.items").isEmpty());
        assertThat(sheet.getItems().getFirst().getSnapshot()).isSameAs(before);
        mvc.perform(get("/api/factory/costings/1?includeArchived=true").principal(auth)).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(2));
        assertThatThrownBy(()->service.update(auth,1L,new Save("edit",0L,List.of()))).hasMessageContaining("Archived");
        verifyNoInteractions(photos);
    }
    @Test void archiveEndpointsRejectForeignMissingStaleAndUnprivilegedRequests() throws Exception {
        MockMvc mvc=deletionApi();
        for(String path:List.of("/api/factory/costings/1/archive","/api/factory/costings/1/items/2/archive")) {
            mvc.perform(post(path).contentType("application/json").content("{\"version\":0}")).andExpect(status().isUnauthorized());
            mvc.perform(post(path).principal(auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN")).contentType("application/json").content("{\"version\":0}")).andExpect(status().isForbidden());
            for(String body:List.of("{}","{\"version\":-1}"))
                mvc.perform(post(path).principal(auth).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));
        when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
        var other=auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");
        mvc.perform(post("/api/factory/costings/1/items/2/archive").principal(other).contentType("application/json").content("{\"version\":0}")).andExpect(status().isNotFound());
        verify(repo,never()).flush();verifyNoInteractions(photos);
    }
    @Test void deleteEndpointsAllowBothStatusesAndReturnExpectedResponses() throws Exception {
        MockMvc mvc=deletionApi();
        for(CostingSheet.Status status:CostingSheet.Status.values()) {
            sheet.setStatus(CostingSheet.Status.DRAFT);
            // Reinsert the fixture for the second controller call; repository deletion is mocked.
            if(sheet.getItems().isEmpty()) {
                CostingItem i=new CostingItem();i.setId(2L);i.setClientItemId("local-1");i.setInputs(CostingCalculatorTest.input());
                sheet.getItems().add(i);
            }
            if(status==CostingSheet.Status.FINALIZED)service.finalizeSheet(auth,1L,0L);
            mvc.perform(delete("/api/factory/costings/1/items/2?version=0").principal(auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                    .andExpect(jsonPath("$.status").value(status.name()))
                    .andExpect(jsonPath("$.totals.totalItems").value(0));
            mvc.perform(delete("/api/factory/costings/1?version=0").principal(auth))
                    .andExpect(status().isNoContent()).andExpect(content().string(""));
        }
        verify(repo,times(2)).delete(sheet);
    }
    @Test void deletionEndpointsValidateVersionsMissingRecordsAndAuthorization() throws Exception {
        MockMvc mvc=deletionApi();
        for(String path:List.of("/api/factory/costings/1","/api/factory/costings/1/items/2")) {
            mvc.perform(delete(path+"?version=1").principal(auth)).andExpect(status().isConflict());
            for(String query:List.of("","?version=-1","?version=oops"))
                mvc.perform(delete(path+query).principal(auth)).andExpect(status().isBadRequest());
            mvc.perform(delete(path+"?version=0")).andExpect(status().isUnauthorized());
            for(Authentication denied:List.of(auth(AccountPrincipal.AccountType.STAFF,10,"ROLE_ADMIN"),
                    auth(AccountPrincipal.AccountType.USER,10,"ROLE_CASHIER")))
                mvc.perform(delete(path+"?version=0").principal(denied)).andExpect(status().isForbidden());
            shop.setBusinessType("RESTAURANT");
            mvc.perform(delete(path+"?version=0").principal(auth)).andExpect(status().isForbidden());
            shop.setBusinessType("FACTORY");
        }
        mvc.perform(delete("/api/factory/costings/999?version=0").principal(auth)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/factory/costings/999/items/2?version=0").principal(auth)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/factory/costings/1/items/999?version=0").principal(auth)).andExpect(status().isNotFound());
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).shopId(20L).role(Role.ADMIN).build()));
        when(shops.findById(20L)).thenReturn(Optional.of(Shop.builder().id(20L).businessType("FACTORY").build()));
        var other=auth(AccountPrincipal.AccountType.USER,20,"ROLE_ADMIN");
        for(String path:List.of("/api/factory/costings/1","/api/factory/costings/1/items/2"))
            mvc.perform(delete(path+"?version=0").principal(other)).andExpect(status().isNotFound());
        verify(repo,never()).delete(any());verify(repo,never()).flush();verifyNoInteractions(photos);
    }
}
