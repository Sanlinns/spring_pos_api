package com.binhlaig.pos.modules.product;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.admin.Shop;
import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.common.GlobalExceptionHandler;
import com.binhlaig.pos.shopfeature.ShopFeatureService;
import com.binhlaig.pos.storage.FileStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProductUnitApiTest {
    ProductRepository repo;
    StockService stock;
    MockMvc mvc;
    Product product;
    ProductService service;

    @BeforeEach void setup() {
        repo = mock(ProductRepository.class);
        stock = mock(StockService.class);
        var accounts = mock(AccountContextService.class);
        when(accounts.resolve(any())).thenReturn(new AccountContextService.Context(
                new AccountPrincipal(AccountPrincipal.AccountType.USER, 1L, 10L, UUID.randomUUID()),
                Shop.builder().id(10L).build(), "owner", "owner", "ADMIN"));
        service = new ProductService(repo, mock(FileStorageService.class), accounts,
                new ObjectMapper(), mock(PlanLimitService.class), stock, mock(StockRequestService.class));
        product = Product.builder().id(23L).shopId(10L).sku("RICE").productName("Rice")
                .barcode("123").unit("ပိသာ").build();
        when(repo.save(any(Product.class))).thenAnswer(inv -> {
            product = inv.getArgument(0);
            product.setId(23L);
            return product;
        });
        when(repo.findByIdAndShopIdForUpdate(23L, 10L)).thenAnswer(inv -> Optional.of(product));
        mvc = MockMvcBuilders.standaloneSetup(new ProductController(service, mock(ShopFeatureService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder create() {
        return multipart("/api/products").param("sku", "RICE")
                .param("product_name", "Rice").param("product_price", "1000");
    }
    MockMultipartHttpServletRequestBuilder update() {
        return multipart(HttpMethod.PUT, "/api/products/23");
    }

    @Test void createPersistsTrimmedUnitAndAllReadEndpointsReturnIt() throws Exception {
        mvc.perform(create().param("unit", " ပိသာ "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unit").value("ပိသာ"));
        assertThat(product.getUnit()).isEqualTo("ပိသာ");
        assertThat(product.getShopId()).isEqualTo(10L);
        verify(stock).initialize(product);
        verify(stock).recordOpening(product);
        when(repo.findByShopId(10L)).thenReturn(List.of(product));
        when(repo.findByIdAndShopId(23L, 10L)).thenReturn(Optional.of(product));
        when(repo.findByBarcodeAndShopId("123", 10L)).thenReturn(Optional.of(product));
        mvc.perform(get("/api/products")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].unit").value("ပိသာ"));
        mvc.perform(get("/api/products/23")).andExpect(status().isOk())
                .andExpect(jsonPath("$.unit").value("ပိသာ"));
        mvc.perform(get("/api/products/by-barcode/123")).andExpect(status().isOk())
                .andExpect(jsonPath("$.unit").value("ပိသာ"));
    }
    @Test void miniShopProductCreationAcceptsOmittedAndExplicitZeroOpeningStock() throws Exception {
        mvc.perform(multipart("/api/products").param("sku","ONION-RED")
                .param("product_name","Red onions").param("product_price","19500").param("unit","viss"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.product_quantity_amount").value(0))
                .andExpect(jsonPath("$.product_price").value(19500));
        mvc.perform(multipart("/api/products").param("sku","ONION-PACK")
                .param("product_name","Onion 10 kyattha pack").param("product_price","2000")
                .param("unit","pack").param("product_quantity_amount","0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.product_quantity_amount").value(0))
                .andExpect(jsonPath("$.product_price").value(2000));
        verify(stock,times(2)).initialize(any(Product.class));
    }

    @Test void updateOmittedPreservesAndBlankClearsUnit() throws Exception {
        mvc.perform(update()).andExpect(status().isOk()).andExpect(jsonPath("$.unit").value("ပိသာ"));
        assertThat(product.getUnit()).isEqualTo("ပိသာ");
        mvc.perform(update().param("unit", " kg ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.unit").value("kg"));
        mvc.perform(update().param("unit", "   ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.unit").isEmpty());
        assertThat(product.getUnit()).isNull();
        verifyNoInteractions(stock);
    }

    @Test void overThirtyCharactersReturns400OnBothWrites() throws Exception {
        mvc.perform(create().param("unit", "က".repeat(31))).andExpect(status().isBadRequest());
        mvc.perform(update().param("unit", "က".repeat(31))).andExpect(status().isBadRequest());
        verify(repo, never()).save(any());
        assertThat(product.getUnit()).isEqualTo("ပိသာ");
    }

    @Test void thirtyUnicodeCodePointsAreAccepted() throws Exception {
        String unit = "\uD83C\uDF3E".repeat(30);
        mvc.perform(create().param("unit", " " + unit + " ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.unit").value(unit));
    }

    @Test void legacyServiceCallersPreserveUnitOnUpdateAndAllowCreateWithoutUnit() throws Exception {
        assertThat(service.update(23L, null, null, null, null, null, null,
                ProductType.OTHER, null, null, null).unit()).isEqualTo("ပိသာ");
        assertThat(service.create("NEW", "New", java.math.BigDecimal.ONE, java.math.BigDecimal.ZERO,
                null, null, ProductType.OTHER, null, null, null).unit()).isNull();
    }

    @Test void updateCannotCrossShopOrChangeStock() throws Exception {
        when(repo.findByIdAndShopIdForUpdate(23L, 10L)).thenReturn(Optional.empty());
        mvc.perform(update().param("unit", "kg").param("shop_id", "20"))
                .andExpect(status().isNotFound());
        mvc.perform(update().param("unit", "kg").param("product_quantity_amount", "5"))
                .andExpect(status().isBadRequest());
        verify(repo, never()).save(any());
    }
}
