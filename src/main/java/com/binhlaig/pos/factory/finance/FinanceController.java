package com.binhlaig.pos.factory.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.time.LocalDate;
import java.util.*;

@RestController @RequiredArgsConstructor @RequestMapping("/api/factory/finance")
public class FinanceController {
    private final FinanceService service;
    @GetMapping("/daily/preview") public Object preview(Authentication a,@RequestParam LocalDate date){return service.preview(a,date);}
    @PostMapping("/daily/close") public Object close(Authentication a,@RequestBody FinanceService.Close request){return service.close(a,request);}
    @GetMapping("/closes") public Object list(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size){return service.list(a,page,size);}
    @GetMapping("/closes/{id}") public Object detail(Authentication a,@PathVariable UUID id){return service.detail(a,id);}
    @ExceptionHandler(FinanceService.Conflict.class) public ResponseEntity<?> conflict(FinanceService.Conflict e){return ResponseEntity.status(409).body(Map.of("code",e.code,"details",e.details));}
}




