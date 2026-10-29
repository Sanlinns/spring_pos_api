package com.binhlaig.pos.factory.deletion;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/api/factory/deletions") @RequiredArgsConstructor
public class FactoryDeletionController {
 private final FactoryDeletionService service;
 @GetMapping("/{module}/{id}/eligibility") public Object preview(Authentication a,@PathVariable String module,@PathVariable long id,@RequestParam Map<String,String> fields){return service.preview(a,module,id,fields);}
 @DeleteMapping("/{module}/{id}") public Object delete(Authentication a,@PathVariable String module,@PathVariable long id,@Valid @RequestBody FactoryDeletionService.DeleteRequest request){return service.delete(a,module,id,request);}
 @GetMapping("/packing-products/archives") public Object archives(Authentication a){return service.archives(a);}
 @PostMapping("/packing-products/{id}/archive") public Object archive(Authentication a,@PathVariable long id,@Valid @RequestBody FactoryDeletionService.ArchiveRequest request){return service.archive(a,id,request,true);}
 @PostMapping("/packing-products/{id}/restore") public Object restore(Authentication a,@PathVariable long id,@Valid @RequestBody FactoryDeletionService.ArchiveRequest request){return service.archive(a,id,request,false);}
}
