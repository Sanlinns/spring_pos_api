package com.binhlaig.pos.admin;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.modules.product.ProductRepository;
import com.binhlaig.pos.receipt.repository.PosReceiptRepository;
import com.binhlaig.pos.staff.repository.StaffRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class MiniShopFeaturesTest {
 ShopRepository shops=mock(ShopRepository.class);
 ShopFeatureRepository features=mock(ShopFeatureRepository.class);
 UserRepository users=mock(UserRepository.class);
 ShopFeatureService service=new ShopFeatureService(features,shops,users,mock(JwtService.class));
 ShopFeature feature=ShopFeature.builder().shopId(10L).shopCode("SHOP").dashboardEnabled(true).productsEnabled(true).posRegisterEnabled(true)
    .receiptsEnabled(true).staffEnabled(true).restaurantPosEnabled(true).restaurantTablesEnabled(true).restaurantKitchenEnabled(true)
    .restaurantOrdersEnabled(true).allowRestaurant(true).allowKitchen(true).allowTableOrder(true).build();
 @BeforeEach void setup() { when(features.findByShopId(10L)).thenReturn(Optional.of(feature)); }
 @ParameterizedTest @EnumSource(BusinessType.class)
 void retailAccessAndExistingTypeRestaurantBehaviorArePreserved(BusinessType type) {
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).shopCode("SHOP").businessType(type.name()).build()));
  for(var key:List.of(FeatureKey.DASHBOARD,FeatureKey.PRODUCTS,FeatureKey.POS_REGISTER,FeatureKey.RECEIPTS,FeatureKey.STAFF)) service.requireFeature(10L,key);
  for(var key:List.of(FeatureKey.RESTAURANT_POS,FeatureKey.RESTAURANT_TABLES,FeatureKey.RESTAURANT_KITCHEN,FeatureKey.RESTAURANT_ORDERS)) {
   if(type==BusinessType.MINI_SHOP) assertThatThrownBy(()->service.requireFeature(10L,key)).isInstanceOf(FeatureDisabledException.class);
   else service.requireFeature(10L,key);
  }
  if(type==BusinessType.MINI_SHOP) {
   var result=service.getOrCreateForCurrentShop(10L,"SHOP");
   assertThat(result.getAllowRestaurant()).isFalse();assertThat(result.getRestaurantKitchenEnabled()).isFalse();
   assertThat(result.getProductsEnabled()).isTrue();assertThat(result.getStaffEnabled()).isTrue();
  }
 }
 @Test void retailFlagsAndPlanGuardsStillApply() {
  when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).shopCode("SHOP").businessType("MINI_SHOP").build()));
  feature.setProductsEnabled(false);assertThatThrownBy(()->service.requireFeature(10L,FeatureKey.PRODUCTS)).isInstanceOf(FeatureDisabledException.class);
  var plans=new PlanLimitService(shops,mock(SubscriptionPlanRepository.class),mock(ShopUsageMonthlyRepository.class),mock(ShopPlanOverrideRepository.class),
    mock(StaffRepository.class),mock(ProductRepository.class),mock(PosReceiptRepository.class),features,mock(com.binhlaig.pos.auth.session.SessionStore.class));
  assertThatThrownBy(()->plans.assertCanUseRestaurant(10L)).isInstanceOf(FeatureDisabledException.class);
  assertThatThrownBy(()->plans.assertCanUseKitchen(10L)).isInstanceOf(FeatureDisabledException.class);
  assertThatThrownBy(()->plans.assertCanUseTableOrder(10L)).isInstanceOf(FeatureDisabledException.class);
 }
 @Test void planResponseMasksRestaurantEvenWithLegacyGrants() {
  var me=new com.binhlaig.pos.me.MeService(users,shops,null,null,null,null,features,null,null,null);
  var plan=SubscriptionPlan.builder().allowRestaurant(true).allowKitchen(true).allowTableOrder(true).allowAnalytics(true).build();
  com.binhlaig.pos.me.dto.PlanFeaturesDto result=org.springframework.test.util.ReflectionTestUtils.invokeMethod(me,"featuresFrom",10L,"SHOP",plan,"MINI_SHOP");
  assertThat(result.getAllowRestaurant()).isFalse();assertThat(result.getAllowKitchen()).isFalse();assertThat(result.getAllowTableOrder()).isFalse();assertThat(result.getAllowAnalytics()).isTrue();
 }
 @Test void adminTypeEditSynchronizesOnlySelectedShop() {
  var shop=Shop.builder().id(10L).businessType("SUPERMARKET").build();
  var owner=User.builder().shopId(10L).businessType(BusinessType.SUPERMARKET).build();
  when(shops.findById(10L)).thenReturn(Optional.of(shop));when(shops.save(shop)).thenReturn(shop);when(users.findAllByShopId(10L)).thenReturn(List.of(owner));
  var admin=new AdminShopService(shops,users,mock(org.springframework.security.crypto.password.PasswordEncoder.class),mock(com.binhlaig.pos.storage.FileStorageService.class));
  assertThat(admin.changeBusinessType(10L,new com.binhlaig.pos.admin.dto.ChangeBusinessTypeRequest("MINI_SHOP")).businessType()).isEqualTo("MINI_SHOP");
  assertThat(owner.getBusinessType()).isEqualTo(BusinessType.MINI_SHOP);verify(users).findAllByShopId(10L);verifyNoMoreInteractions(users);
 }

 @Test void priceOverridesStillRequireExistingShopPermissionAndRejectFactory() {
  var accounts=mock(AccountContextService.class);var shop=Shop.builder().id(10L).businessType("MINI_SHOP").build();
  var principal=new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID());
  when(accounts.resolve(any())).thenReturn(new AccountContextService.Context(principal,shop,"owner","Owner","ADMIN"));
  var env=new org.springframework.mock.env.MockEnvironment().withProperty("pos.receipts.shops.10.price-override.enabled","false");
  var policy=new com.binhlaig.pos.receipt.service.PosPriceOverridePolicy(accounts,env,mock(org.springframework.jdbc.core.JdbcTemplate.class));
  var product=com.binhlaig.pos.modules.product.Product.builder().shopId(10L).build();
  assertThatThrownBy(()->policy.authorize(product,java.math.BigDecimal.ONE)).hasMessageContaining("403");
  env.setProperty("pos.receipts.shops.10.price-override.enabled","true");
  assertThat(policy.authorize(product,java.math.BigDecimal.ONE).getShopId()).isEqualTo(10L);
  shop.setBusinessType("FACTORY");
  assertThatThrownBy(()->policy.authorize(product,java.math.BigDecimal.ONE)).hasMessageContaining("403");
 }
}
