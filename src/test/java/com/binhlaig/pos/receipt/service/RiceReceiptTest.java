package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.factory.stock.FactoryStockService;
import com.binhlaig.pos.modules.product.*;
import com.binhlaig.pos.receipt.dto.*;
import com.binhlaig.pos.receipt.entity.PosReceipt;
import com.binhlaig.pos.receipt.repository.PosReceiptRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RiceReceiptTest {
    ProductRepository products;
    PosReceiptRepository receipts;
    StockMovementRepository movements;
    FactoryStockService factory;
    PosReceiptService service;
    Product product;
    ReceiptCreateRequest request;
    AuthenticatedUserInfo user;
    MockEnvironment overrideEnvironment;
    com.binhlaig.pos.auth.AccountContextService accounts;
    @BeforeEach void setup() {
        products = mock(ProductRepository.class); receipts = mock(PosReceiptRepository.class);
        movements = mock(StockMovementRepository.class); factory = mock(FactoryStockService.class);
        StockRequestService requests = mock(StockRequestService.class);
        when(requests.execute(any(), any(), any(), any(), any(), any()))
                .thenAnswer(i -> ((java.util.function.Supplier<?>) i.getArgument(5)).get());
        accounts = mock(com.binhlaig.pos.auth.AccountContextService.class);
        overrideEnvironment = new MockEnvironment();
        when(accounts.resolve(any())).thenReturn(overrideContext(false,10L,"SUPERMARKET"));
        service = new PosReceiptService(receipts, products, mock(PlanLimitService.class), factory,
                new StockService(movements, factory), requests, new PosPriceOverridePolicy(accounts,overrideEnvironment,mock(org.springframework.jdbc.core.JdbcTemplate.class)));
        product = Product.builder().id(101L).shopId(10L).productName("Onion").unit("viss")
                .productPrice(new BigDecimal("8000")).productDiscount(BigDecimal.ZERO)
                .productQuantityAmount(new BigDecimal("25.50")).soldQuantity(BigDecimal.ZERO).build();
        when(products.findByIdAndShopIdForUpdate(101L, 10L)).thenReturn(Optional.of(product));
        when(receipts.save(any())).thenAnswer(i -> { PosReceipt r = i.getArgument(0); r.setId(1L); return r; });
        request = ReceiptCreateRequest.builder().requestId("decimal").paymentMethod("CASH")
                .items(List.of(ReceiptItemRequest.builder().productId("101").qty(new BigDecimal("0.25")).build())).build();
        user = AuthenticatedUserInfo.builder().shopId(10L).userId(3L).role("STAFF").name("Real staff").build();
    }

    @ParameterizedTest @ValueSource(strings={"0.125","0.250","0.500","1.500"})
    void fractionalPyiUsesExactCatalogPricing(String value) {
        product.setUnit("pyi"); product.setProductPrice(new BigDecimal("6000"));
        var item=request.getItems().getFirst(); item.setQty(new BigDecimal(value));
        item.setSaleUnit("STOCK"); item.setSaleQuantity(item.getQty());
        var result=service.createReceipt(request,user);
        assertThat(result.getGrandTotal()).isEqualByComparingTo(item.getQty().multiply(new BigDecimal("6000")));
        assertThat(product.getProductQuantityAmount()).isEqualByComparingTo(new BigDecimal("25.50").subtract(item.getQty()));
    }
    @ParameterizedTest @ValueSource(ints={1,2,4,8})
    void cupsRequireExplicitConfigurationAndPreserveSnapshots(int cans) {
        product.setUnit("pyi"); product.setPyiCupEnabled(true); product.setProductPrice(new BigDecimal("6000"));
        var item=request.getItems().getFirst(); item.setSaleUnit("CUP"); item.setSaleQuantity(BigDecimal.valueOf(cans));
        item.setQty(new BigDecimal("0.125").multiply(item.getSaleQuantity()));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo(BigDecimal.valueOf(750L*cans));
        verify(receipts).save(argThat(r->r.getItems().getFirst().getConversionFactorSnapshot().compareTo(new BigDecimal("0.125"))==0
                && r.getItems().getFirst().getStockUnit().equals("pyi")));
    }
    @ParameterizedTest @ValueSource(strings={"0","-1","0.1234"})
    void invalidPyiQuantityRejectedBeforeMutation(String value) {
        product.setUnit("pyi");request.getItems().getFirst().setQty(new BigDecimal(value));
        assertThatThrownBy(()->service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        verifyNoInteractions(movements);
    }
    @Test void cupMetadataMustAgreeAndMustBeEnabled() {
        product.setUnit("pyi");var item=request.getItems().getFirst();item.setQty(new BigDecimal("0.125"));
        item.setSaleUnit("CUP");item.setSaleQuantity(BigDecimal.ONE);
        assertThatThrownBy(()->service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        product.setPyiCupEnabled(true);item.setSaleQuantity(new BigDecimal("2"));
        assertThatThrownBy(()->service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        item.setSaleQuantity(new BigDecimal("0.5"));
        assertThatThrownBy(()->service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        verifyNoInteractions(movements);
    }
    @Test void proportionalRoundingUsesExistingMoneyBoundary() {
        product.setUnit("pyi");product.setProductPrice(new BigDecimal("6000.03"));
        request.getItems().getFirst().setQty(new BigDecimal("0.125"));
        assertThat(service.createReceipt(request,user).getGrandTotal()).isEqualByComparingTo("750.00");
    }
    @Test void pyiDoesNotGrantCustomPricePermission() {
        product.setUnit("pyi");var item=request.getItems().getFirst();item.setQty(new BigDecimal("0.125"));item.setPrice(BigDecimal.ONE);
        assertThatThrownBy(()->service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        verifyNoInteractions(movements);
    }
    private com.binhlaig.pos.auth.AccountContextService.Context overrideContext(boolean allowed,Long shop,String type) {
        var principal=new com.binhlaig.pos.auth.AccountPrincipal(com.binhlaig.pos.auth.AccountPrincipal.AccountType.USER,3L,shop,UUID.randomUUID());
        return new com.binhlaig.pos.auth.AccountContextService.Context(principal,
          com.binhlaig.pos.admin.Shop.builder().id(shop).businessType(type).build(),"staff","Staff","STAFF");
    }

    @Test void oneEighthPieceIsRejected() {
        product.setUnit("piece");request.getItems().getFirst().setQty(new BigDecimal("0.125"));
        assertThatThrownBy(()->service.createReceipt(request,user)).isInstanceOf(ReceiptPricingException.class);
        verifyNoInteractions(movements);
    }

    @Test void kyatthaSnapshotUsesDisplayUnitLabel() {
        var item=request.getItems().getFirst();item.setQty(new BigDecimal("0.25"));item.setSaleUnit("KYATTHA");item.setSaleQuantity(new BigDecimal("25"));
        service.createReceipt(request,user);
        verify(receipts).save(argThat(r->r.getItems().getFirst().getConversionFactorSnapshot().compareTo(new BigDecimal("0.01"))==0
            && r.getItems().getFirst().getSaleUnitLabel().equals("\u1000\u103b\u1015\u103a\u101e\u102c\u1038")));
    }
}
