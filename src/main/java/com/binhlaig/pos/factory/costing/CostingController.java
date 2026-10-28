package com.binhlaig.pos.factory.costing;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.core.Authentication;
import org.springframework.data.domain.Page;
import org.springframework.http.*;
import java.io.IOException;
import static com.binhlaig.pos.factory.costing.CostingDtos.*;

@RestController @RequestMapping("/api/factory/costings") @RequiredArgsConstructor
public class CostingController {
    private final CostingService service;
    @PostMapping public ResponseEntity<Sheet> create(Authentication a, @RequestBody Save request) {
        Sheet s = service.create(a, request);
        return ResponseEntity.created(java.net.URI.create("/api/factory/costings/" + s.id())).body(s);
    }
    @GetMapping public Page<Sheet> list(Authentication a, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size, @RequestParam(defaultValue="") String search,
            @RequestParam(required=false) CostingSheet.Status status) { return service.list(a, page, size, search, status); }
    @GetMapping("/{id}") public Sheet get(Authentication a, @PathVariable Long id,
            @RequestParam(defaultValue="false") boolean includeArchived) { return service.get(a, id, includeArchived); }
    @PostMapping("/{id}/archive") public Sheet archive(Authentication a, @PathVariable Long id, @RequestBody Version r) {
        return service.archive(a, id, r.version());
    }
    @PostMapping("/{id}/items/{itemId}/archive") public Sheet archiveItem(Authentication a, @PathVariable Long id,
            @PathVariable Long itemId, @RequestBody Version r) { return service.archiveItem(a, id, itemId, r.version()); }
    @PutMapping("/{id}") public Sheet update(Authentication a, @PathVariable Long id, @RequestBody Save r) { return service.update(a, id, r); }
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(Authentication a, @PathVariable Long id, @RequestParam Long version) {
        service.delete(a, id, version); return ResponseEntity.noContent().build();
    }
    @DeleteMapping("/{id}/items/{itemId}") public Sheet deleteItem(Authentication a, @PathVariable Long id,
            @PathVariable Long itemId, @RequestParam Long version) { return service.deleteItem(a, id, itemId, version); }
    @PostMapping("/{id}/finalize") public Sheet finalizeSheet(Authentication a, @PathVariable Long id, @RequestBody Version r) { return service.finalizeSheet(a, id, r.version()); }
    @PostMapping("/{id}/copy") public Sheet copy(Authentication a, @PathVariable Long id, @RequestBody Version r) { return service.copy(a, id, r.version()); }
    @PutMapping(value="/{id}/items/{itemId}/images/{slot}", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Sheet upload(Authentication a, @PathVariable Long id, @PathVariable Long itemId, @PathVariable Slot slot,
            @RequestParam Long version, @RequestPart("file") MultipartFile file) throws IOException { return service.upload(a, id, itemId, slot, version, file); }
    @GetMapping("/{id}/items/{itemId}/images/{slot}")
    public ResponseEntity<byte[]> image(Authentication a, @PathVariable Long id, @PathVariable Long itemId, @PathVariable Slot slot) throws IOException {
        Image image = service.image(a, id, itemId, slot);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.metadata().contentType()))
                .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff").body(image.bytes());
    }
    @DeleteMapping("/{id}/items/{itemId}/images/{slot}") public Sheet deleteImage(Authentication a, @PathVariable Long id,
            @PathVariable Long itemId, @PathVariable Slot slot, @RequestParam Long version) { return service.deleteImage(a, id, itemId, slot, version); }
}
