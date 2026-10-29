package com.binhlaig.pos.factory.packing;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.admin.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PackingDeletePermissionTest {
 @Test void requiresAuthenticatedFactoryOwnerBeforeDatabaseMutation(){
  var db=mock(JdbcTemplate.class);var users=mock(UserRepository.class);var shops=mock(ShopRepository.class);var json=new ObjectMapper();
  var service=new PackingService(db,json,users,shops);var id=UUID.randomUUID();var request=json.createObjectNode().put("version",0);
  assertThatThrownBy(()->service.delete(null,id,request)).hasMessageContaining("401");
  var p=new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID());
  var user=new User();user.setShopId(10L);user.setRole(Role.CASHIER);when(users.findById(7L)).thenReturn(Optional.of(user));
  var auth=new UsernamePasswordAuthenticationToken(p,null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
  assertThatThrownBy(()->service.delete(auth,id,request)).hasMessageContaining("403");
  user.setRole(Role.ADMIN);var shop=new Shop();shop.setBusinessType("RETAIL");when(shops.findById(10L)).thenReturn(Optional.of(shop));
  assertThatThrownBy(()->service.delete(auth,id,request)).hasMessageContaining("403");
  shop.setBusinessType("FACTORY");var noAuthority=new UsernamePasswordAuthenticationToken(p,null,List.of());
  assertThatThrownBy(()->service.delete(noAuthority,id,request)).hasMessageContaining("403");
  verifyNoInteractions(db);
 }
}
