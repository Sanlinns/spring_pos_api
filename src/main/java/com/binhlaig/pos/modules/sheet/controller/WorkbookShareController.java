package com.binhlaig.pos.modules.sheet.controller;
import com.binhlaig.pos.modules.sheet.dto.ShareMutationRequest;
import com.binhlaig.pos.modules.sheet.service.WorkbookShareService;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.security.Principal;
import java.util.UUID;
@RestController
@RequestMapping("/api/sheet")
public class WorkbookShareController {
 private final WorkbookShareService service;
 public WorkbookShareController(WorkbookShareService service) {this.service=service;}
 @PostMapping("/workbooks/{workbookId}/shares") @ResponseStatus(HttpStatus.CREATED)
 public Object create(Principal p,@PathVariable UUID workbookId,@RequestBody ShareMutationRequest request) {return service.create(p.getName(),workbookId,request);}
 @GetMapping("/workbooks/{workbookId}/shares")
 public Object list(Principal p,@PathVariable UUID workbookId) {return service.list(p.getName(),workbookId);}
 @GetMapping("/shares/{shareId}/token")
 public org.springframework.http.ResponseEntity<WorkbookShareService.Token> token(Principal p,@PathVariable UUID shareId) {
  return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore().cachePrivate())
   .body(service.token(p.getName(),shareId));
 }
 @PatchMapping("/shares/{shareId}")
 public Object update(Principal p,@PathVariable UUID shareId,@RequestBody ShareMutationRequest request) {return service.update(p.getName(),shareId,request);}
 @DeleteMapping("/shares/{shareId}") @ResponseStatus(HttpStatus.NO_CONTENT)
 public void delete(Principal p,@PathVariable UUID shareId) {service.delete(p.getName(),shareId);}
}
