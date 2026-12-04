package com.binhlaig.pos.modules.sheet.controller;
import com.binhlaig.pos.modules.sheet.dto.*;
import com.binhlaig.pos.modules.sheet.service.WorkbookService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.Page;
import java.security.Principal;
import java.util.UUID;
@RestController @RequestMapping("/api/sheet/workbooks")
public class WorkbookController {
 private final WorkbookService service;
 public WorkbookController(WorkbookService service) {this.service=service;}
 @PostMapping({"","/"}) @ResponseStatus(HttpStatus.CREATED)
 public WorkbookResponse create(Principal p,@Valid @RequestBody CreateWorkbookRequest r) {return service.create(p.getName(),r);}
 @GetMapping({"","/","/trash"})
 public WorkbookPageResponse list(Principal p,jakarta.servlet.http.HttpServletRequest request,
 @RequestParam(defaultValue="false") boolean starred,@RequestParam(defaultValue="") String search,
 @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
 @RequestParam(defaultValue="updatedAt") String sort,@RequestParam(defaultValue="desc") String direction,
 @RequestParam(defaultValue="false") boolean recent) {
 return WorkbookPageResponse.from(service.list(p.getName(),request.getRequestURI().endsWith("/trash"),starred,search,page,size,recent?"lastOpenedAt":sort,direction));}
 @GetMapping("/{id}") public WorkbookResponse open(Principal p,@PathVariable UUID id) {return service.open(p.getName(),id);}
 @PutMapping("/{id}") public WorkbookResponse save(Principal p,@PathVariable UUID id,@Valid @RequestBody UpdateWorkbookRequest r) {return service.save(p.getName(),id,r);}
 @PatchMapping("/{id}/name") public WorkbookResponse rename(Principal p,@PathVariable UUID id,@Valid @RequestBody RenameWorkbookRequest r) {return service.rename(p.getName(),id,r);}
 @PatchMapping("/{id}/star") public WorkbookResponse star(Principal p,@PathVariable UUID id,@Valid @RequestBody StarWorkbookRequest r) {return service.star(p.getName(),id,r);}
 @PostMapping("/{id}/duplicate") @ResponseStatus(HttpStatus.CREATED) public WorkbookResponse duplicate(Principal p,@PathVariable UUID id) {return service.duplicate(p.getName(),id);}
 @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void trash(Principal p,@PathVariable UUID id) {service.trash(p.getName(),id);}
 @PostMapping("/{id}/restore") public WorkbookResponse restore(Principal p,@PathVariable UUID id) {return service.restore(p.getName(),id);}
 @DeleteMapping("/{id}/permanent") @ResponseStatus(HttpStatus.NO_CONTENT) public void permanent(Principal p,@PathVariable UUID id) {service.permanent(p.getName(),id);}
}
