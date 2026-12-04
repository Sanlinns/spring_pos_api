package com.binhlaig.pos.modules.sheet.controller;
import com.binhlaig.pos.modules.sheet.dto.SharedWorkbookUpdateRequest;
import com.binhlaig.pos.modules.sheet.service.WorkbookShareService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/sheet/public")
public class PublicWorkbookController {
 private final WorkbookShareService service;
 public PublicWorkbookController(WorkbookShareService service) {this.service=service;}
 @GetMapping("/{token}") public Object open(@PathVariable String token) {return service.open(token);}
 @PutMapping("/{token}") public Object save(@PathVariable String token,@Valid @RequestBody SharedWorkbookUpdateRequest request) {return service.save(token,request);}
}
