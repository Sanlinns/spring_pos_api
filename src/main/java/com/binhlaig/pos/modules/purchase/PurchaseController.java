package com.binhlaig.pos.modules.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.List;
import static com.binhlaig.pos.modules.purchase.PurchaseDtos.*;

@RestController @RequestMapping("/api/purchases") @RequiredArgsConstructor
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
public class PurchaseController {
    private final PurchaseService service;
    private final PurchaseReportService reports;
    @GetMapping public Page<JsonNode> list(Authentication a,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) String search,@RequestParam(required=false) Long supplierId,@RequestParam(required=false) Status status,
            @RequestParam(required=false) PaymentStatus paymentStatus,@RequestParam(required=false) LocalDate fromDate,@RequestParam(required=false) LocalDate toDate) {
        return service.list(a,page,size,search,supplierId,status,paymentStatus,fromDate,toDate);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public JsonNode create(Authentication a,@Valid @RequestBody Save r) { return service.create(a,r); }
    @GetMapping("/{id}") public JsonNode get(Authentication a,@PathVariable long id) { return service.get(a,id); }
    @PutMapping("/{id}") public JsonNode update(Authentication a,@PathVariable long id,@Valid @RequestBody Save r) { return service.update(a,id,r); }
    @PostMapping("/{id}/confirm") public JsonNode confirm(Authentication a,@PathVariable long id,@Valid @RequestBody Confirm r) { return service.confirm(a,id,r); }
    @PostMapping("/{id}/cancel") public JsonNode cancel(Authentication a,@PathVariable long id,@Valid @RequestBody Cancel r) { return service.cancel(a,id,r); }
    @PostMapping("/{id}/returns") @ResponseStatus(HttpStatus.CREATED) public JsonNode returnGoods(Authentication a,@PathVariable long id,@Valid @RequestBody ReturnGoods r) { return service.returnGoods(a,id,r); }
    @PostMapping("/{id}/reverse") public JsonNode reverse(Authentication a,@PathVariable long id,@Valid @RequestBody Reverse r) { return service.reverse(a,id,r); }
    @PostMapping("/{id}/refunds") @ResponseStatus(HttpStatus.CREATED) public JsonNode refund(Authentication a,@PathVariable long id,@Valid @RequestBody Refund r) { return service.refund(a,id,r); }
    @GetMapping("/{id}/payments") public List<JsonNode> payments(Authentication a,@PathVariable long id) { return service.payments(a,id); }
    @PostMapping("/{id}/payments") @ResponseStatus(HttpStatus.CREATED) public JsonNode pay(Authentication a,@PathVariable long id,@Valid @RequestBody Payment r) { return service.payment(a,id,r); }
    @GetMapping("/summary") public JsonNode summary(Authentication a,@RequestParam(required=false) LocalDate fromDate,@RequestParam(required=false) LocalDate toDate) { return reports.summary(a,fromDate,toDate); }
    @GetMapping("/reports/daily") public List<JsonNode> daily(Authentication a,@RequestParam(required=false) LocalDate fromDate,@RequestParam(required=false) LocalDate toDate) { return reports.period(a,fromDate,toDate,false); }
    @GetMapping("/reports/monthly") public List<JsonNode> monthly(Authentication a,@RequestParam(required=false) LocalDate fromDate,@RequestParam(required=false) LocalDate toDate) { return reports.period(a,fromDate,toDate,true); }
    @GetMapping("/reports/outstanding") public List<JsonNode> outstanding(Authentication a) { return reports.outstanding(a); }
    @PutMapping("/products/{productId}/opening-cost") public JsonNode opening(Authentication a,@PathVariable long productId,@Valid @RequestBody OpeningCost r) { return service.openingCost(a,productId,r); }
    @PutMapping("/products/{productId}/conversions") public JsonNode conversion(Authentication a,@PathVariable long productId,@Valid @RequestBody Conversion r) { return service.conversion(a,productId,r); }
    @GetMapping("/requests/{operation}/{requestId}") public JsonNode request(Authentication a,@PathVariable String operation,@PathVariable String requestId) { return service.requestStatus(a,operation,requestId); }
}
