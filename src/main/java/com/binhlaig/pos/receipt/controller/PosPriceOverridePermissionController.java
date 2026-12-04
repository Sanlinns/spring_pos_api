package com.binhlaig.pos.receipt.controller;

import com.binhlaig.pos.receipt.service.PosPriceOverridePermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/pos/price-override-permissions")
@RequiredArgsConstructor
public class PosPriceOverridePermissionController {
    private final PosPriceOverridePermissionService permissions;
    private final com.binhlaig.pos.receipt.service.PosPriceOverridePolicy policy;
    public record Grant(Boolean allowed) {}
    @GetMapping
    public List<Map<String, Object>> list(Authentication authentication) { return permissions.list(authentication); }
    @PutMapping("/{staffAccountId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void set(@PathVariable Long staffAccountId, @RequestBody Grant grant, Authentication authentication) {
        permissions.set(authentication, staffAccountId, grant == null ? null : grant.allowed());
    }
    @PutMapping("/users/{userAccountId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void setUser(@PathVariable Long userAccountId, @RequestBody Grant grant, Authentication authentication) {
        permissions.setUser(authentication, userAccountId, grant == null ? null : grant.allowed());
    }
    @GetMapping("/me")
    public com.binhlaig.pos.receipt.service.PosPriceOverridePolicy.Access me(Authentication authentication) {
        return policy.inspect(authentication);
    }
}
