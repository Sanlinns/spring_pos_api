package com.binhlaig.pos.factory.dispatch;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.UUID;

@RestController @RequiredArgsConstructor @RequestMapping("/api/factory/dispatches")
public class DispatchController {
    private final DispatchService service;

    @GetMapping("/sources")
    public Object sources(Authentication auth,
            @RequestParam(required=false) UUID orderId,@RequestParam(required=false) UUID buyerId,
            @RequestParam(defaultValue="") String search,@RequestParam(required=false) String barcode,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        return service.list(auth,new DispatchService.Filters(orderId,buyerId,search,barcode,from,to,null,page,size),true);
    }
    @GetMapping("/sources/{orderId}")
    public Object source(Authentication auth,@PathVariable UUID orderId) { return service.source(auth,orderId); }

    @GetMapping
    public Object list(Authentication auth,
            @RequestParam(required=false) UUID orderId,@RequestParam(required=false) UUID buyerId,
            @RequestParam(defaultValue="") String search,@RequestParam(required=false) String barcode,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required=false) String status,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        return service.list(auth,new DispatchService.Filters(orderId,buyerId,search,barcode,from,to,status,page,size),false);
    }
    @PostMapping
    public Object create(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestBody DispatchService.Save request) {
        return service.create(auth,key,request);
    }
    @GetMapping("/{id}")
    public Object get(Authentication auth,@PathVariable UUID id) { return service.get(auth,id); }
    @PutMapping("/{id}")
    public Object update(Authentication auth,@PathVariable UUID id,@RequestBody DispatchService.Save request) {
        return service.update(auth,id,request);
    }
    @PostMapping("/{id}/confirm")
    public Object confirm(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestBody DispatchService.Version request) {
        return service.transition(auth,id,"confirm",key,request);
    }
    @PostMapping("/{id}/cancel")
    public Object cancel(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@RequestBody DispatchService.Version request) {
        return service.transition(auth,id,"cancel",key,request);
    }
}
