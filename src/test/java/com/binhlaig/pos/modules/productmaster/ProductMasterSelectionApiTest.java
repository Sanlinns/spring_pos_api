package com.binhlaig.pos.modules.productmaster;
import com.binhlaig.pos.common.GlobalExceptionHandler;
import com.binhlaig.pos.modules.product.*;
import com.binhlaig.pos.modules.product.dto.ProductResponse;
import com.binhlaig.pos.shopfeature.ShopFeatureService;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProductMasterSelectionApiTest {
    ProductService products; ShopFeatureService features; MockMvc mvc;
    @BeforeEach void setup() {
        products=mock(ProductService.class); features=mock(ShopFeatureService.class);
        mvc=MockMvcBuilders.standaloneSetup(new ProductController(products,features)).setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    @Test void selectedMasterAllowsOmittedDefaultsWithoutChangingExistingFieldNamesOrStatus() throws Exception {
        when(products.create(any(),isNull(),any(),any(),any(),isNull(),isNull(),isNull(),any(),any(),isNull(),isNull(),isNull(),any(),any(),isNull(),isNull(),any(),any(),eq(12L)))
                .thenReturn(ProductResponse.from(Product.builder().id(23L).productMasterId(12L).sku("ONION").productName("Onions").unit("viss").build()));
        mvc.perform(multipart("/api/products").header("Authorization","Bearer test").param("sku","ONION")
                .param("product_price","19500").param("barcode","BC-ONION").param("note","Retail note").param("productMasterId","12"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(23)).andExpect(jsonPath("$.productMasterId").value(12))
                .andExpect(jsonPath("$.product_name").value("Onions"));
        verify(features).requireFeatureFromAuthorization("Bearer test",com.binhlaig.pos.shopfeature.FeatureKey.PRODUCTS);
    }
    @Test void legacyNameRemainsRequiredAndUnknownMasterTypeIsNotSilentlyChanged() throws Exception {
        mvc.perform(multipart("/api/products").param("sku","ONION").param("product_price","1"))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/products").param("sku","ONION").param("product_price","1")
                .param("productMasterId","12").param("productType","UNKNOWN"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PRODUCT_MASTER"));
        mvc.perform(multipart("/api/products").param("sku","ONION").param("product_price","1")
                .param("productMasterId","12").param("productType","FOOD").param("product_type","DRINK"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PRODUCT_MASTER_FIELD_MISMATCH"));
        verifyNoInteractions(products);
    }
}
