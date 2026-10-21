package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.shop.RegionCurrency;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import org.springframework.security.core.Authentication;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static com.binhlaig.pos.factory.costing.CostingDtos.*;

@Service @RequiredArgsConstructor @Transactional @Slf4j
public class CostingService {
    private final CostingRepository sheets;
    private final UserRepository users;
    private final ShopRepository shops;
    private final CostingCalculator calculator;
    private final PhotoStorage photos;

    private AccountPrincipal owner(Authentication auth) {
        AccountPrincipal p = AccountPrincipal.require(auth);
        User user = p.requireUser(users);
        if (user.getRole() != Role.ADMIN || auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN")))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner/admin USER required");
        Shop shop = shops.findById(p.shopId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Shop unavailable"));
        if (!"FACTORY".equals(shop.getBusinessType()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "FACTORY business required");
        return p;
    }
    private CostingSheet find(Authentication auth, Long id) {
        return sheets.findByIdAndShopId(id, owner(auth).shopId()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Costing sheet not found"));
    }
    private void version(CostingSheet s, Long version) {
        if (version == null || version < 0) throw new IllegalArgumentException("Nonnegative version required");
        if (!Objects.equals(s.getVersion(), version)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Costing changed; reload before retrying");
    }
    private void editable(CostingSheet s) {
        if (s.getStatus() != CostingSheet.Status.DRAFT) throw new ResponseStatusException(HttpStatus.CONFLICT, "Finalized costing is read-only; copy to a draft");
    }
    private void touch(CostingSheet s) { s.setUpdatedAt(Instant.now()); }
    private void apply(CostingSheet s, Save request) {
        if (request == null || request.title() == null || request.title().isBlank() || request.title().length() > 200
                || request.items() == null || request.items().size() > 100) throw new IllegalArgumentException("Title and up to 100 items required");
        Set<String> ids = new HashSet<>();
        for (CostingInput input : request.items()) {
            calculator.validate(input);
            if (!ids.add(input.clientItemId())) throw new IllegalArgumentException("Duplicate clientItemId");
        }
        Map<String, CostingItem> old = new HashMap<>();
        s.getItems().forEach(i -> old.put(i.getClientItemId(), i));
        List<CostingItem> removed = s.getItems().stream().filter(i -> !ids.contains(i.getClientItemId())).toList();
        for (CostingItem item : removed) { removePhotosAfterCommit(item); s.getItems().remove(item); }
        if (!removed.isEmpty()) { touch(s); sheets.flush(); }
        int order = 0;
        for (CostingInput input : request.items()) {
            CostingItem item = old.get(input.clientItemId());
            if (item == null) {
                item = new CostingItem(); item.setSheet(s); item.setClientItemId(input.clientItemId()); s.getItems().add(item);
            }
            item.setDisplayOrder(order++); item.setInputs(input);
        }
        s.setTitle(request.title().strip()); touch(s);
    }
    public Sheet create(Authentication auth, Save request) {
        AccountPrincipal p = owner(auth);
        CostingSheet s = new CostingSheet(); s.setShopId(p.shopId()); s.setCreatedByAccountId(p.accountId());
        s.setCurrencyCode(RegionCurrency.forRegion(shops.findById(p.shopId()).orElseThrow().getRegion()).code());
        apply(s, request); return response(sheets.saveAndFlush(s));
    }
    @Transactional(readOnly = true)
    public Sheet get(Authentication auth, Long id) { return response(find(auth, id)); }
    @Transactional(readOnly = true)
    public Page<Sheet> list(Authentication auth, int page, int size, String search, CostingSheet.Status status) {
        AccountPrincipal p = owner(auth);
        if (page < 0 || size < 1 || size > 100 || search.length() > 200) throw new IllegalArgumentException("Invalid pagination or search");
        return sheets.search(p.shopId(), status, search, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "updatedAt", "id"))).map(this::response);
    }
    public Sheet update(Authentication auth, Long id, Save request) {
        CostingSheet s = find(auth, id); version(s, request.version()); editable(s); apply(s, request);
        sheets.flush(); return response(s);
    }
    public void delete(Authentication auth, Long id, Long v) {
        CostingSheet s = find(auth, id); version(s, v);
        s.getItems().forEach(this::removePhotosAfterCommit); sheets.delete(s); sheets.flush();
    }
    public Sheet deleteItem(Authentication auth, Long id, Long itemId, Long v) {
        CostingSheet s = find(auth, id); version(s, v);
        CostingItem removed = item(s, itemId);
        removePhotosAfterCommit(removed);
        s.getItems().remove(removed);
        // Do not rewrite siblings or snapshots, including on finalized sheets.
        touch(s); sheets.flush(); return response(s);
    }
    public Sheet finalizeSheet(Authentication auth, Long id, Long v) {
        CostingSheet s = find(auth, id); version(s, v);
        if (s.getStatus() == CostingSheet.Status.FINALIZED) return response(s);
        if (s.getItems().isEmpty()) throw new IllegalArgumentException("At least one complete item required");
        for (CostingItem i : s.getItems()) {
            CostingCalculator.Result result = calculator.calculate(i.getInputs());
            if (!result.ready()) throw new IllegalArgumentException("Incomplete item " + i.getClientItemId() + ": " + result.errors());
            i.setSnapshot(result);
        }
        sheets.flush();
        s.setCalculationVersion(CostingCalculator.VERSION); s.setStatus(CostingSheet.Status.FINALIZED);
        s.setFinalizedAt(Instant.now()); touch(s); sheets.flush(); return response(s);
    }
    public Sheet copy(Authentication auth, Long id, Long v) {
        CostingSheet source = find(auth, id); version(source, v);
        CostingSheet draft = new CostingSheet(); draft.setShopId(source.getShopId());
        draft.setCreatedByAccountId(AccountPrincipal.require(auth).accountId()); draft.setCurrencyCode(source.getCurrencyCode());
        apply(draft, new Save(source.getTitle(), null, source.getItems().stream().map(CostingItem::getInputs).toList()));
        // Each copy owns independent files, so deleting either sheet cannot break the other.
        for (int n = 0; n < source.getItems().size(); n++) {
            CostingItem from = source.getItems().get(n), to = draft.getItems().get(n);
            for (Slot slot : Slot.values()) {
                String key = key(from, slot);
                if (key != null) {
                    try {
                        PhotoStorage.Stored stored = photos.copy(key, metadata(from, slot));
                        cleanupNewOnRollback(stored.key()); setPhoto(to, slot, stored);
                    } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
                }
            }
        }
        return response(sheets.saveAndFlush(draft));
    }
    private CostingItem item(CostingSheet s, Long id) {
        return s.getItems().stream().filter(i -> i.getId().equals(id)).findFirst().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Costing item not found"));
    }
    private String key(CostingItem i, Slot slot) { return slot == Slot.ORIGINAL ? i.getOriginalImageStorageKey() : i.getPackagedImageStorageKey(); }
    private PhotoStorage.Metadata metadata(CostingItem i, Slot slot) { return slot == Slot.ORIGINAL ? i.getOriginalMetadata() : i.getPackagedMetadata(); }
    private void setPhoto(CostingItem i, Slot slot, PhotoStorage.Stored file) {
        if (slot == Slot.ORIGINAL) { i.setOriginalImageStorageKey(file == null ? null : file.key()); i.setOriginalMetadata(file == null ? null : file.metadata()); }
        else { i.setPackagedImageStorageKey(file == null ? null : file.key()); i.setPackagedMetadata(file == null ? null : file.metadata()); }
    }
    public Sheet upload(Authentication auth, Long id, Long itemId, Slot slot, Long v, MultipartFile file) throws IOException {
        CostingSheet s = find(auth, id); version(s, v); editable(s); CostingItem i = item(s, itemId);
        PhotoStorage.Stored stored = photos.write(file); cleanupNewOnRollback(stored.key());
        deleteAfterCommit(key(i, slot)); setPhoto(i, slot, stored); touch(s); sheets.flush(); return response(s);
    }
    public Sheet deleteImage(Authentication auth, Long id, Long itemId, Slot slot, Long v) {
        CostingSheet s = find(auth, id); version(s, v); editable(s); CostingItem i = item(s, itemId);
        deleteAfterCommit(key(i, slot)); setPhoto(i, slot, null); touch(s); sheets.flush(); return response(s);
    }
    @Transactional(readOnly = true)
    public Image image(Authentication auth, Long id, Long itemId, Slot slot) throws IOException {
        CostingItem i = item(find(auth, id), itemId); String key = key(i, slot);
        if (key == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Costing photo not found");
        return new Image(photos.read(key), metadata(i, slot));
    }
    private void removePhotosAfterCommit(CostingItem i) { deleteAfterCommit(i.getOriginalImageStorageKey()); deleteAfterCommit(i.getPackagedImageStorageKey()); }
    private void deleteQuietly(String key) {
        if (key != null) try { photos.delete(key); } catch (IOException ex) { log.error("Costing photo cleanup failed for {}", key, ex); }
    }
    private void deleteAfterCommit(String key) {
        if (key != null) TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { deleteQuietly(key); }
        });
    }
    private void cleanupNewOnRollback(String key) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) { if (status != STATUS_COMMITTED) deleteQuietly(key); }
        });
    }
    Sheet response(CostingSheet s) {
        List<Item> items = s.getItems().stream().sorted(Comparator.comparingInt(CostingItem::getDisplayOrder)).map(i ->
                new Item(i.getId(), i.getClientItemId(), i.getDisplayOrder(), i.getInputs(), i.getOriginalImageStorageKey() != null,
                        i.getPackagedImageStorageKey() != null, i.getOriginalMetadata(), i.getPackagedMetadata(),
                        s.getStatus() == CostingSheet.Status.FINALIZED ? i.getSnapshot() : calculator.calculate(i.getInputs()))).toList();
        List<CostingCalculator.Result> valid = items.stream().map(Item::calculation).filter(CostingCalculator.Result::ready).toList();
        BigDecimal cost = sum(valid, "packedCost"), revenue = sum(valid, "revenue"), discounted = sum(valid, "discountedRevenue");
        Totals totals = new Totals(valid.size(), items.size(), valid.isEmpty() ? null : cost,
                valid.isEmpty() ? null : revenue, valid.isEmpty() ? null : revenue.subtract(cost), margin(revenue, cost),
                valid.isEmpty() ? null : discounted, valid.isEmpty() ? null : discounted.subtract(cost), margin(discounted, cost));
        return new Sheet(s.getId(), s.getTitle(), s.getCurrencyCode(), s.getStatus(), s.getCalculationVersion(), s.getVersion(),
                s.getCreatedAt(), s.getUpdatedAt(), s.getFinalizedAt(), items, totals);
    }
    private BigDecimal sum(List<CostingCalculator.Result> results, String key) { return results.stream().map(r -> r.values().get(key)).reduce(BigDecimal.ZERO, BigDecimal::add); }
    private BigDecimal margin(BigDecimal revenue, BigDecimal cost) { return revenue.signum() == 0 ? null : CostingCalculator.div(revenue.subtract(cost), revenue).multiply(CostingCalculator.H); }
}
