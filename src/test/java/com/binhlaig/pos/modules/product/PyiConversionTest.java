package com.binhlaig.pos.modules.product;
import com.binhlaig.pos.modules.productcategory.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.shopfeature.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class PyiConversionTest {
 private final AccountContextService accounts=mock(AccountContextService.class);
 private final ShopFeatureService features=mock(ShopFeatureService.class);
 private final StockRequestService locks=mock(StockRequestService.class);
 private final ProductRepository products=mock(ProductRepository.class);
 private final PyiConversionController controller=new PyiConversionController(new CatalogAccess(accounts,features,mock(PlanLimitService.class),locks),products);
 private final Product rice=Product.builder().id(23L).shopId(10L).unit("pyi").productQuantityAmount(new BigDecimal("25.125")).build();
 @BeforeEach void setup() {
  var principal=new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID());
  when(accounts.requireOwner(null)).thenReturn(new AccountContextService.Context(principal,Shop.builder().id(10L).build(),"owner","Owner","ADMIN"));
  when(products.findByIdAndShopIdForUpdate(23L,10L)).thenReturn(Optional.of(rice));
  when(products.save(any())).thenAnswer(i->i.getArgument(0));
 }
 @Test void activationReturnsConventionAndNeverChangesStock() {
  var result=controller.configure(null,23L,new PyiConversionController.Configuration(true,new BigDecimal("8")));
  assertThat(result.saleConversion().stockQuantityPerSaleUnit()).isEqualByComparingTo("0.125");
  assertThat(result.supportedQuantityPrecision()).isEqualTo(3);
  assertThat(rice.getProductQuantityAmount()).isEqualByComparingTo("25.125");
  verify(locks).lockShop(10L); verify(features).requireFeature(10L,FeatureKey.PRODUCTS);
  assertThat(controller.configure(null,23L,new PyiConversionController.Configuration(false,new BigDecimal("8"))).saleConversion()).isNull();
 }
 @ParameterizedTest @ValueSource(strings={"0","-8","7","8.001","16"})
 void unsupportedConventionRejected(String factor) {
  assertThatThrownBy(()->controller.configure(null,23L,new PyiConversionController.Configuration(true,new BigDecimal(factor))))
    .isInstanceOfSatisfying(CatalogException.class,e->assertThat(e.getCode()).isEqualTo("INVALID_SALE_CONVERSION"));
  verify(products,never()).save(any());
 }
 @Test void nonPyiCannotActivate() {
  rice.setUnit("viss");assertThatThrownBy(()->controller.configure(null,23L,new PyiConversionController.Configuration(true,new BigDecimal("8")))).isInstanceOf(CatalogException.class);
 }
 @Test void anotherShopCannotFindProduct() {
  when(products.findByIdAndShopIdForUpdate(23L,10L)).thenReturn(Optional.empty());
  assertThatThrownBy(()->controller.configure(null,23L,new PyiConversionController.Configuration(true,new BigDecimal("8"))))
    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
  verify(products,never()).save(any());
 }
 @Test void ownerAndFeatureChecksRunBeforeProductLookup() {
  when(accounts.requireOwner(null)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN));
  assertThatThrownBy(()->controller.configure(null,23L,new PyiConversionController.Configuration(true,new BigDecimal("8")))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
  verifyNoInteractions(products);
 }
}
