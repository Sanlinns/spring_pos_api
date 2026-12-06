package com.binhlaig.pos.modules.product;

import com.binhlaig.pos.admin.PlanLimitService;
import com.binhlaig.pos.modules.product.dto.StockOperationRequest;
import com.binhlaig.pos.receipt.dto.*;
import com.binhlaig.pos.receipt.repository.PosReceiptRepository;
import com.binhlaig.pos.receipt.service.PosReceiptService;
import com.binhlaig.pos.restaurant.auth.*;
import com.binhlaig.pos.restaurant.payment.*;
import com.binhlaig.pos.restaurant.repository.RestaurantTableRepository;
import com.binhlaig.pos.storage.FileStorageService;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

// Explicitly opt in with a DISPOSABLE database; never reads .env or the application's DB URL.
@EnabledIfEnvironmentVariable(named = "STOCK_TEST_URL", matches = "jdbc:postgresql://.*")
@ActiveProfiles("stock-integration")
@SpringBootTest(classes = StockIntegrationTest.Config.class, properties = {
        "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false", "logging.level.org.hibernate.SQL=OFF",
        "spring.datasource.username=postgres", "spring.datasource.password=",
        "spring.jpa.open-in-view=false"
})
class StockIntegrationTest {
    @Configuration(proxyBeanMethods = false) @Profile("stock-integration")
    @EnableAutoConfiguration(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
    @EntityScan("com.binhlaig.pos")
    @EnableJpaRepositories(basePackageClasses = {ProductRepository.class, PosReceiptRepository.class, RestaurantPaymentRepository.class})
    @Import({StockService.class, StockRequestService.class, ProductService.class,
            PosReceiptService.class, com.binhlaig.pos.receipt.service.PosPriceOverridePolicy.class,
            com.binhlaig.pos.receipt.service.PosPriceOverridePermissionService.class, RestaurantPaymentService.class})
    static class Config {}
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.binhlaig.pos.factory.stock.FactoryStockService factoryStock;

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("STOCK_TEST_URL");
        if (!url.endsWith("/stock_test")) throw new IllegalArgumentException("Use a disposable stock_test database");
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("STOCK_TEST_PASSWORD", ""));
    }

    @Autowired ProductRepository products;
    @Autowired StockMovementRepository movements;
    @Autowired StockRequestRepository requests;
    @Autowired PosReceiptRepository receipts;
    @Autowired RestaurantOrderRepository orders;
    @Autowired StockService stock;
    @Autowired ProductService productService;
    @Autowired PosReceiptService pos;
    @Autowired RestaurantPaymentService restaurant;
    @Autowired PlatformTransactionManager transactions;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @MockitoBean PlanLimitService limits;
    @MockitoBean FileStorageService storage;
    @MockitoBean com.binhlaig.pos.auth.AccountContextService accounts;
    @MockitoBean RestaurantAuthContext restaurantAuth;
    @MockitoBean RestaurantTableRepository tables;
    @MockitoBean com.binhlaig.pos.shopfeature.ShopFeatureService features;
    @Autowired com.binhlaig.pos.receipt.service.PosPriceOverridePermissionService overridePermissions;

    @BeforeEach void login() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS pos_price_override_permissions(shop_id BIGINT NOT NULL,staff_id BIGINT,user_id BIGINT,allowed BOOLEAN NOT NULL,granted_by_user_id BIGINT NOT NULL,updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),UNIQUE(shop_id,staff_id),UNIQUE(shop_id,user_id))");
        // This JDBC-only fixture is outside Hibernate create-drop; isolate grants between tests/runs.
        jdbc.execute("TRUNCATE TABLE pos_price_override_permissions");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("stock-test", "n/a"));
        when(accounts.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context(10L));
        when(accounts.requireOwner(org.mockito.ArgumentMatchers.any())).thenReturn(context(10L));
        when(restaurantAuth.fromAuthorizationHeader("test")).thenReturn(new RestaurantSession(10L, "TEST"));
    }
    @AfterEach void logout() { SecurityContextHolder.clearContext(); }

    private Product create(String amount) {
        return new TransactionTemplate(transactions).execute(tx -> {
            Product p = Product.builder().sku(UUID.randomUUID().toString()).name("Test").productName("Test")
                    .productPrice(BigDecimal.ONE).productQuantityAmount(new BigDecimal(amount))
                    .productDiscount(BigDecimal.ZERO).shopId(10L).availableForSale(true).build();
            stock.initialize(p);
            products.saveAndFlush(p);
            stock.recordOpening(p);
            return p;
        });
    }
    private ReceiptCreateRequest sale(Product p, int qty) {
        return ReceiptCreateRequest.builder().requestId(UUID.randomUUID().toString()).staffId("test")
                .paymentMethod("CASH").items(List.of(ReceiptItemRequest.builder().productId(p.getId().toString()).qty(BigDecimal.valueOf(qty)).build())).build();
    }
    private ReceiptResponse checkout(ReceiptCreateRequest request) {
        return pos.createReceipt(request, AuthenticatedUserInfo.builder().shopId(10L).build());
    }

    private Product countProduct() {
        Product p=create("10");
        return new TransactionTemplate(transactions).execute(tx -> {
            var locked=products.findByIdAndShopIdForUpdate(p.getId(),10L).orElseThrow();
            locked.setUnit("package"); locked.setProductPrice(new BigDecimal("1000"));
            return products.saveAndFlush(locked);
        });
    }
    private ReceiptCreateRequest countCustomSale(Product p) {
        var request=sale(p,3); var item=request.getItems().getFirst();
        item.setSaleUnit("STOCK"); item.setSaleQuantity(new BigDecimal("3"));
        item.setPrice(new BigDecimal("1200")); item.setCustomLineTotal(new BigDecimal("3600"));
        item.setLineTotal(new BigDecimal("3600"));
        return request;
    }
    @Test void countCustomTotalRetryAndMultipleLinesPreservePricesAndDeductOnce() {
        Product p=countProduct(); var request=countCustomSale(p);
        request.setItems(List.of(request.getItems().getFirst(),ReceiptItemRequest.builder()
                .productId(p.getId().toString()).qty(new BigDecimal("2")).price(new BigDecimal("1000"))
                .customLineTotal(new BigDecimal("1500")).lineTotal(new BigDecimal("1500")).build()));
        var first=checkout(request);
        assertThat(first.getGrandTotal()).isEqualByComparingTo("5100");
        assertThat(checkout(request).getId()).isEqualTo(first.getId());
        var stored=products.findById(p.getId()).orElseThrow();
        assertThat(stored.getProductQuantityAmount()).isEqualByComparingTo("5");
        assertThat(stored.getProductPrice()).isEqualByComparingTo("1000");
        var lines=pos.getReceiptByNo(first.getReceiptNo(),AuthenticatedUserInfo.builder().shopId(10L).build()).getItems();
        assertThat(lines).hasSize(2);
        assertThat(lines).extracting(ReceiptItemResponse::getLineTotal)
                .usingComparatorForType(BigDecimal::compareTo,BigDecimal.class)
                .containsExactlyInAnyOrder(new BigDecimal("3600"),new BigDecimal("1500"));
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE")).count()).isEqualTo(2);
    }
    @Test void invalidCountCustomReceiptRollsBackStockLedgerAndIdempotencyThenAllowsRetry() {
        Product p=countProduct(); var request=countCustomSale(p); request.setGrandTotal(BigDecimal.ONE);
        assertThatThrownBy(() -> checkout(request)).isInstanceOf(com.binhlaig.pos.receipt.service.ReceiptPricingException.class);
        var stored=products.findById(p.getId()).orElseThrow();
        assertThat(stored.getProductQuantityAmount()).isEqualByComparingTo("10");
        assertThat(stored.getProductPrice()).isEqualByComparingTo("1000");
        assertThat(requests.findByShopIdAndRequestKey(10L,request.getRequestId())).isEmpty();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE")).count()).isZero();
        request.setGrandTotal(new BigDecimal("3600"));
        assertThat(checkout(request).getGrandTotal()).isEqualByComparingTo("3600");
    }

    @Test void softDeletionMigrationRetainsExistingRowsAsActive() throws Exception {
        String migration = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/resources/db/migration/V27__product_soft_deletion.sql"));
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            // The temp table shadows products only on this connection and disappears at commit.
            jdbc.execute("CREATE TEMP TABLE products (id BIGINT, shop_id BIGINT, product_quantity_amount NUMERIC) ON COMMIT DROP");
            jdbc.execute("INSERT INTO products VALUES (1, 10, 15)");
            jdbc.execute(migration);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE deleted_at IS NULL AND product_quantity_amount = 15", Long.class)).isEqualTo(1L);
        });
    }

    @Test void softDeletionPreservesReceiptAndStockHistoryAndExcludesActiveQueries() throws Exception {
        Product p = create("10");
        var originalSale = sale(p, 2);
        var receipt = checkout(originalSale);
        long historyCount = movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count();
        long activeCount = products.countByShopId(10L);
        when(accounts.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context(11L));
        assertThatThrownBy(() -> productService.delete(p.getId())).hasMessageContaining("404");
        assertThat(products.findById(p.getId()).orElseThrow().getDeletedAt()).isNull();
        when(accounts.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context(10L));
        productService.delete(p.getId());
        var deletedAt = products.findById(p.getId()).orElseThrow().getDeletedAt();
        productService.delete(p.getId());
        Product archived = products.findById(p.getId()).orElseThrow();
        assertThat(archived.getDeletedAt()).isEqualTo(deletedAt);
        assertThat(archived.getProductQuantityAmount()).isEqualByComparingTo("8");
        assertThat(products.countByShopId(10L)).isEqualTo(activeCount - 1);
        assertThat(products.findByShopId(10L)).extracting(Product::getId).doesNotContain(p.getId());
        assertThat(products.searchByShopId(10L, p.getSku())).isEmpty();
        assertThat(productService.listMine(null, "all", null, null, null, null))
                .extracting(com.binhlaig.pos.modules.product.dto.ProductResponse::id).doesNotContain(p.getId());
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(historyCount);
        assertThat(receipts.findById(receipt.getId())).isPresent();
        assertThat(pos.getReceiptByNo(receipt.getReceiptNo(), AuthenticatedUserInfo.builder().shopId(10L).build())
                .getItems()).extracting(ReceiptItemResponse::getProductName).containsExactly("Test");
        // Replay returns the historical snapshot, while a new sale is rejected.
        assertThat(checkout(originalSale).getId()).isEqualTo(receipt.getId());
        assertThatThrownBy(() -> checkout(sale(p, 1))).hasMessageContaining("unavailable for sale");
        assertThat(productService.getById(p.getId()).remainingStock()).isEqualByComparingTo("8");
    }

    @Test void archivedProductsCannotStartRestaurantSalesButExistingOrdersComplete() throws Exception {
        Product p = create("10");
        RestaurantPaymentItemRequest item = new RestaurantPaymentItemRequest();
        item.setProductId(p.getId()); item.setQuantity(2); item.setItemName("Test");
        item.setUnitPrice(BigDecimal.ONE); item.setTotalPrice(BigDecimal.TWO);
        RestaurantPaymentRequest request = new RestaurantPaymentRequest();
        request.setRequestId(UUID.randomUUID().toString()); request.setOrderType("TAKEAWAY");
        request.setPaymentMethod("CASH"); request.setTotal(BigDecimal.TWO); request.setItems(List.of(item));
        RestaurantOrder order = new TransactionTemplate(transactions).execute(tx -> {
            RestaurantOrder existing = RestaurantOrder.builder().orderNo(UUID.randomUUID().toString())
                    .shopId(10L).shopCode("TEST").tableId(778L).status("OPEN").orderType("TAKEAWAY").total(BigDecimal.TWO).build();
            existing.addItem(RestaurantOrderItem.builder().productId(p.getId()).itemName("Test")
                    .quantity(2).unitPrice(BigDecimal.ONE).totalPrice(BigDecimal.TWO).build());
            return orders.saveAndFlush(existing);
        });
        productService.delete(p.getId());
        assertThatThrownBy(() -> restaurant.createPayment(request, "test")).hasMessageContaining("unavailable for sale");
        request.setTableId(778L);
        when(tables.findByIdAndShopId(778L, 10L)).thenReturn(Optional.of(
                com.binhlaig.pos.restaurant.entity.RestaurantTable.builder().id(778L).tableNo("TEST").shopId(10L).build()));
        item.setQuantity(3);
        assertThatThrownBy(() -> restaurant.createPayment(request, "test")).hasMessageContaining("unavailable for sale");
        item.setQuantity(2);
        var payment = restaurant.createPayment(request, "test");
        assertThat(payment.getOrderId()).isEqualTo(order.getId());
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("8");
        assertThat(restaurant.getShopPayments("test")).extracting(RestaurantPaymentListResponse::getOrderNo).contains(order.getOrderNo());
    }

    @Test void createApiInitializesTrackingAndEditRejectsOverwrite() throws Exception {
        var response = productService.create(UUID.randomUUID().toString(), "Test", BigDecimal.ONE,
                new BigDecimal("100"), null, null, ProductType.OTHER, BigDecimal.ZERO, null, null);
        assertThat(response.totalStock()).isEqualByComparingTo("100");
        assertThat(response.stockTrackingBasis()).isEqualTo("FROM_CREATION");
        assertThatThrownBy(() -> productService.update(response.id(), null, null, null, BigDecimal.TEN,
                null, null, null, null, null, null)).hasMessageContaining("cannot change stock");
        var edited = productService.update(response.id(), null, "New name", null, null,
                null, null, null, null, null, null);
        assertThat(edited.remainingStock()).isEqualByComparingTo("100");
    }

    @Test void posReplenishmentCorrectionAndReplayPreserveEquation() {
        Product p = create("100");
        ReceiptCreateRequest request = sale(p, 30);
        var first = checkout(request);
        assertThat(checkout(request).getId()).isEqualTo(first.getId());
        String addId = UUID.randomUUID().toString();
        var add = new StockOperationRequest(addId, StockOperationRequest.Operation.ADD_STOCK, new BigDecimal("50"), "Delivery");
        var result = productService.operateStock(p.getId(), add);
        assertThat(result.totalStock()).isEqualByComparingTo("150");
        assertThat(result.soldQuantity()).isEqualByComparingTo("30");
        assertThat(result.remainingStock()).isEqualByComparingTo("120");
        productService.operateStock(p.getId(), add);
        var corrected = productService.operateStock(p.getId(), new StockOperationRequest(UUID.randomUUID().toString(),
                StockOperationRequest.Operation.STOCK_CORRECTION, new BigDecimal("-2"), "Count"));
        assertThat(corrected.totalStock()).isEqualByComparingTo("150");
        assertThat(corrected.soldQuantity()).isEqualByComparingTo("30");
        assertThat(corrected.remainingStock()).isEqualByComparingTo("118");
        assertThat(corrected.stockCorrection()).isEqualByComparingTo("-2");
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(4);
        request.getItems().getFirst().setQty(BigDecimal.valueOf(31));
        assertThatThrownBy(() -> checkout(request)).hasMessageContaining("409");
    }

    @Test void failedLaterLineRollsBackEarlierStockMovementAndRequest() {
        Product first = create("10");
        Product second = create("1");
        ReceiptCreateRequest request = sale(first, 3);
        request.setItems(List.of(request.getItems().getFirst(), ReceiptItemRequest.builder().productId(second.getId().toString()).qty(BigDecimal.valueOf(2)).build()));
        long receiptCount = receipts.count();
        assertThatThrownBy(() -> checkout(request)).isInstanceOf(com.binhlaig.pos.receipt.service.ReceiptPricingException.class);
        assertThat(products.findById(first.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("10");
        assertThat(products.findById(first.getId()).orElseThrow().getSoldQuantity()).isZero();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(first.getId())).count()).isEqualTo(1);
        assertThat(requests.findByShopIdAndRequestKey(10L, request.getRequestId())).isEmpty();
        assertThat(receipts.count()).isEqualTo(receiptCount);
    }

    @Test void simultaneousRetriesProduceOneReceiptAndOneSale() throws Exception {
        Product p = create("10");
        ReceiptCreateRequest request = sale(p, 4);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            Callable<Long> task = () -> { go.await(); return checkout(request).getId(); };
            Future<Long> a = executor.submit(task), b = executor.submit(task);
            go.countDown();
            assertThat(a.get(20, TimeUnit.SECONDS)).isEqualTo(b.get(20, TimeUnit.SECONDS));
        }
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("6");
        assertThat(products.findById(p.getId()).orElseThrow().getSoldQuantity()).isEqualByComparingTo("4");
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(2);
    }

    @Test void competingSalesCannotOversell() throws Exception {
        Product p = create("5");
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            Callable<Boolean> task = () -> { go.await(); try { checkout(sale(p, 4)); return true; } catch (com.binhlaig.pos.receipt.service.ReceiptPricingException e) { return false; } };
            Future<Boolean> a = executor.submit(task), b = executor.submit(task);
            go.countDown();
            assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("1");
        assertThat(products.findById(p.getId()).orElseThrow().getSoldQuantity()).isEqualByComparingTo("4");
    }

    @Test void restaurantSaleReplaysOnceAndSharesRequestNamespaceWithPos() {
        Product p = create("10");
        RestaurantPaymentItemRequest item = new RestaurantPaymentItemRequest();
        item.setProductId(p.getId()); item.setQuantity(3); item.setItemName("Test");
        item.setUnitPrice(BigDecimal.ONE); item.setTotalPrice(new BigDecimal("3"));
        RestaurantPaymentRequest request = new RestaurantPaymentRequest();
        request.setRequestId(UUID.randomUUID().toString()); request.setOrderType("TAKEAWAY");
        request.setPaymentMethod("CASH"); request.setTotal(new BigDecimal("3")); request.setItems(List.of(item));
        var first = restaurant.createPayment(request, "test");
        assertThat(restaurant.createPayment(request, "test").getPaymentId()).isEqualTo(first.getPaymentId());
        ReceiptCreateRequest duplicate = sale(p, 3); duplicate.setRequestId(request.getRequestId());
        assertThatThrownBy(() -> checkout(duplicate)).hasMessageContaining("409");
        assertThat(products.findById(p.getId()).orElseThrow().getSoldQuantity()).isEqualByComparingTo("3");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("7");
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(2);
    }

    @Test void stockOperationsCannotAccessAnotherShopAndRequireRequestId() {
        Product p = create("10");
        when(accounts.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context(11L));
        assertThatThrownBy(() -> productService.operateStock(p.getId(), new StockOperationRequest("wrong-shop",
                StockOperationRequest.Operation.ADD_STOCK, BigDecimal.ONE, null))).hasMessageContaining("404");
        var sale = sale(p, 1); sale.setRequestId(null);
        assertThatThrownBy(() -> checkout(sale)).hasMessageContaining("requestId is required");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("10");
    }

    @Test void distinctSimultaneousCheckoutsBothCommitWithoutLostUpdates() throws Exception {
        Product p = create("10");
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            Callable<Long> task = () -> { go.await(); return checkout(sale(p, 2)).getId(); };
            Future<Long> a = executor.submit(task), b = executor.submit(task);
            go.countDown();
            assertThat(a.get(20, TimeUnit.SECONDS)).isNotEqualTo(b.get(20, TimeUnit.SECONDS));
        }
        assertThat(products.findById(p.getId()).orElseThrow().getSoldQuantity()).isEqualByComparingTo("4");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("6");
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(3);
    }

    @Test void restaurantFailureRollsBackEarlierSaleAndCanRetrySameRequest() {
        Product p = create("5");
        RestaurantPaymentItemRequest item = new RestaurantPaymentItemRequest();
        item.setProductId(p.getId()); item.setQuantity(2); item.setItemName("Test");
        item.setUnitPrice(BigDecimal.ONE); item.setTotalPrice(BigDecimal.TWO);
        RestaurantPaymentItemRequest missing = new RestaurantPaymentItemRequest();
        missing.setProductId(Long.MAX_VALUE); missing.setQuantity(1);
        RestaurantPaymentRequest request = new RestaurantPaymentRequest();
        request.setRequestId(UUID.randomUUID().toString()); request.setOrderType("TAKEAWAY");
        request.setPaymentMethod("CASH"); request.setTotal(BigDecimal.TWO); request.setItems(List.of(item, missing));
        assertThatThrownBy(() -> restaurant.createPayment(request, "test")).isInstanceOf(IllegalArgumentException.class);
        assertThat(products.findById(p.getId()).orElseThrow().getSoldQuantity()).isZero();
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("5");
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(1);
        assertThat(requests.findByShopIdAndRequestKey(10L, request.getRequestId())).isEmpty();
        request.setItems(List.of(item));
        restaurant.createPayment(request, "test");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("3");
    }
    private Product weightProduct(String stockAmount) {
        Product p = create(stockAmount);
        return new TransactionTemplate(transactions).execute(tx -> {
            Product locked = products.findByIdAndShopIdForUpdate(p.getId(),10L).orElseThrow();
            locked.setUnit("ပိဿာ"); locked.setProductPrice(new BigDecimal("8000"));
            return products.saveAndFlush(locked);
        });
    }
    private ReceiptCreateRequest weightSale(Product p, String amount) {
        var r = sale(p,1); r.getItems().getFirst().setQty(new BigDecimal(amount)); return r;
    }
    @Test void fractionalCheckoutReplaysAcrossScaleAndPersistsExactLedgerAndReceipt() {
        Product p = weightProduct("25.50"); var r = weightSale(p,"0.25");
        var first = checkout(r); r.getItems().getFirst().setQty(new BigDecimal("0.2500"));
        assertThat(checkout(r).getId()).isEqualTo(first.getId());
        assertThat(first.getGrandTotal()).isEqualByComparingTo("2000");
        var saved = products.findById(p.getId()).orElseThrow();
        assertThat(saved.getProductQuantityAmount()).isEqualByComparingTo("25.25");
        assertThat(saved.getSoldQuantity()).isEqualByComparingTo("0.25");
        assertThat(pos.getReceiptByNo(first.getReceiptNo(),AuthenticatedUserInfo.builder().shopId(10L).build())
                .getItems().getFirst().getQty()).isEqualByComparingTo("0.25");
        var sales = movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE")).toList();
        assertThat(sales).hasSize(1); assertThat(sales.getFirst().getQuantityDelta()).isEqualByComparingTo("-0.25");
        r.getItems().getFirst().setQty(new BigDecimal("0.50"));
        assertThatThrownBy(() -> checkout(r)).hasMessageContaining("409");
    }
    @Test void fractionalConcurrentSalesCannotOversell() throws Exception {
        Product p = weightProduct("0.30");
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            Callable<Boolean> task = () -> { go.await(); try { checkout(weightSale(p,"0.25")); return true; } catch (com.binhlaig.pos.receipt.service.ReceiptPricingException e) { return false; } };
            var a = executor.submit(task); var b = executor.submit(task); go.countDown();
            assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("0.05");
    }
    @Test void invalidGrandTotalRollsBackDecimalLedgerAndAllowsCorrectedRetry() {
        Product p = weightProduct("25.50"); var r = weightSale(p,"0.25"); r.setGrandTotal(BigDecimal.ONE);
        assertThatThrownBy(() -> checkout(r)).hasMessageContaining("grandTotal");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("25.50");
        assertThat(requests.findByShopIdAndRequestKey(10L,r.getRequestId())).isEmpty();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(1);
        r.setGrandTotal(new BigDecimal("2000")); assertThat(checkout(r).getGrandTotal()).isEqualByComparingTo("2000");
    }
    private ReceiptCreateRequest customSale(Product p) {
        var r = weightSale(p,"0.25"); r.getItems().getFirst().setPrice(new BigDecimal("7500"));
        r.setSubtotal(new BigDecimal("1875")); r.setGrandTotal(new BigDecimal("1875"));
        r.setCashGiven(new BigDecimal("2000")); r.setChangeAmount(new BigDecimal("125")); return r;
    }
    @Test void customSaleNormalizesRetryPricesAndPreservesHistoricalPricesAfterCatalogEdit() {
        Product p = weightProduct("0.25"); var r = customSale(p); var first = checkout(r);
        assertThat(first.getGrandTotal()).isEqualByComparingTo("1875");
        assertThat(products.findById(p.getId()).orElseThrow().getProductPrice()).isEqualByComparingTo("8000");
        r.getItems().getFirst().setPrice(new BigDecimal("7500.00")); r.setGrandTotal(new BigDecimal("1875.00"));
        assertThat(checkout(r).getId()).isEqualTo(first.getId());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            var locked = products.findByIdAndShopIdForUpdate(p.getId(),10L).orElseThrow(); locked.setProductPrice(new BigDecimal("9000")); products.saveAndFlush(locked);
        });
        var history = pos.getReceiptByNo(first.getReceiptNo(),AuthenticatedUserInfo.builder().shopId(10L).build());
        assertThat(history.getGrandTotal()).isEqualByComparingTo("1875"); assertThat(history.getChangeAmount()).isEqualByComparingTo("125");
        var line = history.getItems().getFirst(); assertThat(line.getPrice()).isEqualByComparingTo("7500");
        assertThat(line.getOriginalUnitPrice()).isEqualByComparingTo("8000"); assertThat(line.getPriceOverridden()).isTrue();
        assertThat(line.getPriceOverrideUserId()).isEqualTo(1L); assertThat(line.getPriceOverriddenAt()).isNotNull();
        assertThat(checkout(r).getId()).isEqualTo(first.getId());
        r.getItems().getFirst().setPrice(new BigDecimal("7600"));
        assertThatThrownBy(() -> checkout(r)).hasMessageContaining("409");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isZero();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE")).count()).isEqualTo(1);
    }
    @Test void legacyFingerprintStillReplaysAfterUpgrade() throws Exception {
        Product p = create("5"); var r = sale(p,1); var first = checkout(r);
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(r);
        String legacy = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        jdbc.update("UPDATE stock_requests SET fingerprint=? WHERE shop_id=10 AND request_key=?",legacy,r.getRequestId());
        assertThat(checkout(r).getId()).isEqualTo(first.getId());
    }
    @Test void duplicateProductPricesAndInsufficientTenderRollBackCustomSale() {
        Product p = weightProduct("25.50"); var r = customSale(p);
        r.setItems(List.of(r.getItems().getFirst(),ReceiptItemRequest.builder().productId(p.getId().toString()).qty(new BigDecimal("0.25")).price(new BigDecimal("7600")).build()));
        assertThatThrownBy(() -> checkout(r)).hasMessageContaining("subtotal");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("25.50");
        assertThat(requests.findByShopIdAndRequestKey(10L,r.getRequestId())).isEmpty();
        r.setItems(List.of(r.getItems().getFirst())); r.setCashGiven(BigDecimal.ONE);
        assertThatThrownBy(() -> checkout(r)).hasMessageContaining("Insufficient cash");
        assertThat(products.findById(p.getId()).orElseThrow().getSoldQuantity()).isZero();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(1);
    }
    @Test void concurrentCustomCheckoutRetriesCreateOneReceipt() throws Exception {
        Product p = weightProduct("0.25"); var r = customSale(p);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            Callable<Long> task = () -> { go.await(); return checkout(r).getId(); };
            var a = executor.submit(task); var b = executor.submit(task); go.countDown();
            assertThat(a.get(20,TimeUnit.SECONDS)).isEqualTo(b.get(20,TimeUnit.SECONDS));
        }
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isZero();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE")).count()).isEqualTo(1);
    }
    private ReceiptCreateRequest totalSale(Product p, String total) {
        var r=weightSale(p,"0.50"); var item=r.getItems().getFirst();
        item.setPrice(new BigDecimal("4500")); item.setCustomLineTotal(new BigDecimal(total)); item.setLineTotal(new BigDecimal(total));
        item.setSaleUnit("KYATTHA"); item.setSaleQuantity(new BigDecimal("50")); item.setPriceOverride(true);
        r.setSubtotal(new BigDecimal(total)); r.setGrandTotal(new BigDecimal(total)); return r;
    }
    private Product potato(String amount) {
        Product p=weightProduct(amount);
        return new TransactionTemplate(transactions).execute(tx -> {
            var locked=products.findByIdAndShopIdForUpdate(p.getId(),10L).orElseThrow();
            locked.setUnit("ပိသာ"); locked.setProductPrice(new BigDecimal("4500")); return products.saveAndFlush(locked);
        });
    }
    @Test void customTotalPersistsExactAuditAndNormalizedRetryDoesNotDeductAgain() {
        Product p=potato("1.00"); var r=totalSale(p,"5000"); var result=checkout(r);
        assertThat(result.getGrandTotal()).isEqualByComparingTo("5000");
        assertThat(products.findById(p.getId()).orElseThrow().getProductPrice()).isEqualByComparingTo("4500");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("0.50");
        var line=pos.getReceiptByNo(result.getReceiptNo(),AuthenticatedUserInfo.builder().shopId(10L).build()).getItems().getFirst();
        assertThat(line.getQty()).isEqualByComparingTo("0.50"); assertThat(line.getNormalLineTotal()).isEqualByComparingTo("2250");
        assertThat(line.getCustomLineTotal()).isEqualByComparingTo("5000"); assertThat(line.getLineTotal()).isEqualByComparingTo("5000");
        assertThat(line.getEffectiveUnitPrice()).isEqualByComparingTo("10000"); assertThat(line.getPriceDifference()).isEqualByComparingTo("2750");
        assertThat(line.getOriginalUnitPrice()).isEqualByComparingTo("4500"); assertThat(line.getPriceOverrideUserId()).isEqualTo(1L);
        r.getItems().getFirst().setCustomLineTotal(new BigDecimal("5000.00"));
        r.getItems().getFirst().setSaleQuantity(new BigDecimal("50.0"));
        assertThat(checkout(r).getId()).isEqualTo(result.getId());
        r.getItems().getFirst().setCustomLineTotal(new BigDecimal("5001"));
        assertThatThrownBy(() -> checkout(r)).hasMessageContaining("409");
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE")).count()).isEqualTo(1);
    }
    @Test void differentAuthorizedTotalsOnRepeatedProductLinesPersistAndUseCombinedStock() {
        Product p=potato("1.00"); var r=totalSale(p,"5000");
        var second=totalSale(p,"1500").getItems().getFirst(); r.setItems(List.of(r.getItems().getFirst(),second));
        r.setSubtotal(new BigDecimal("6500")); r.setGrandTotal(new BigDecimal("6500"));
        var response=checkout(r);
        var lines=pos.getReceiptByNo(response.getReceiptNo(),AuthenticatedUserInfo.builder().shopId(10L).build()).getItems();
        assertThat(lines).hasSize(2); assertThat(lines).extracting(ReceiptItemResponse::getLineTotal)
                .usingComparatorForType(BigDecimal::compareTo,BigDecimal.class).containsExactlyInAnyOrder(new BigDecimal("5000"),new BigDecimal("1500"));
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isZero();
    }
    @Test void totalMismatchRollsBackCustomAmountAndCanRetryCorrectedPayload() {
        Product p=potato("1.00"); var r=totalSale(p,"5000"); r.setGrandTotal(new BigDecimal("2250"));
        assertThatThrownBy(() -> checkout(r)).isInstanceOfSatisfying(com.binhlaig.pos.receipt.service.ReceiptPricingException.class, error -> {
            assertThat(error.getCode()).isEqualTo("PRICE_TOTAL_MISMATCH");
            assertThat(error.getStatusCode().value()).isEqualTo(409);
            assertThat(error.isRollbackConfirmed()).isTrue();
            var response=new com.binhlaig.pos.common.GlobalExceptionHandler().handleReceiptPricing(error,
                    new org.springframework.mock.web.MockHttpServletRequest("POST","/api/pos/receipts"));
            assertThat(response.getBody().toString()).contains("checkoutOutcome=REJECTED","transactionOutcome=ROLLED_BACK");
        });
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("1.00");
        assertThat(requests.findByShopIdAndRequestKey(10L,r.getRequestId())).isEmpty();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId())).count()).isEqualTo(1);
        r.setGrandTotal(new BigDecimal("5000")); assertThat(checkout(r).getGrandTotal()).isEqualByComparingTo("5000");
    }
    @Test void simultaneousCustomTotalRetriesCommitOneSale() throws Exception {
        Product p=potato("0.50"); var r=totalSale(p,"5000");
        try(ExecutorService pool=Executors.newFixedThreadPool(2)) {
            CountDownLatch go=new CountDownLatch(1); Callable<Long> task=()->{go.await();return checkout(r).getId();};
            var a=pool.submit(task);var b=pool.submit(task);go.countDown();
            assertThat(a.get(20,TimeUnit.SECONDS)).isEqualTo(b.get(20,TimeUnit.SECONDS));
        }
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isZero();
        assertThat(movements.findAll().stream().filter(m -> m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE")).count()).isEqualTo(1);
    }
    @Test void ownerGrantAndRevokeControlStaffPriceOverrides() {
        Long staffId=jdbc.queryForObject("INSERT INTO staff(full_name,email,shop_id,shop_code,role) VALUES('Manager',?,10,'TEST','MANAGER') RETURNING id",Long.class,UUID.randomUUID()+"@test.invalid");
        Product p=potato("1.00");var r=totalSale(p,"5000");
        var principal=new com.binhlaig.pos.auth.AccountPrincipal(com.binhlaig.pos.auth.AccountPrincipal.AccountType.STAFF,staffId,10L,UUID.randomUUID());
        when(accounts.resolve(any())).thenReturn(new com.binhlaig.pos.auth.AccountContextService.Context(principal,context(10L).shop(),null,"Manager","STAFF"));
        assertThatThrownBy(()->checkout(r)).isInstanceOfSatisfying(com.binhlaig.pos.receipt.service.ReceiptPricingException.class,error -> {
            assertThat(error.getStatusCode().value()).isEqualTo(403);
            assertThat(error.isRollbackConfirmed()).isTrue();
            assertThat(error.getPermissionReason()).isEqualTo("ACCOUNT_GRANT_REQUIRED");
            var response=new com.binhlaig.pos.common.GlobalExceptionHandler().handleReceiptPricing(error,
                    new org.springframework.mock.web.MockHttpServletRequest("POST","/api/pos/receipts"));
            assertThat(response.getBody().toString()).contains("confirmedRejection=true","transactionOutcome=ROLLED_BACK");
        });
        overridePermissions.set(null,staffId,true); var first=checkout(r);
        assertThat(pos.getReceiptByNo(first.getReceiptNo(),AuthenticatedUserInfo.builder().shopId(10L).build()).getItems().getFirst().getPriceOverrideStaffId()).isEqualTo(staffId);
        overridePermissions.set(null,staffId,false);
        assertThat(checkout(r).getId()).isEqualTo(first.getId());
        var denied=totalSale(p,"5000"); assertThatThrownBy(()->checkout(denied)).hasMessageContaining("403");
        assertThatThrownBy(()->overridePermissions.set(null,staffId+100000,true)).hasMessageContaining("not found in this shop");
    }
    @Test void cashierUserGrantIsLiveWithoutTokenRefreshAndDoesNotAuthorizeSameIdStaff() {
        Long userId=jdbc.queryForObject("INSERT INTO users(username,password_hash,roles,shop_id,business_type) VALUES(?,'test-only','CASHIER',10,'SUPERMARKET') RETURNING id",Long.class,UUID.randomUUID().toString());
        Product p=potato("1.00");var r=totalSale(p,"5000");
        var principal=new com.binhlaig.pos.auth.AccountPrincipal(com.binhlaig.pos.auth.AccountPrincipal.AccountType.USER,userId,10L,UUID.randomUUID());
        var cashier=new com.binhlaig.pos.auth.AccountContextService.Context(principal,context(10L).shop(),"cashier","Cashier","CASHIER");
        when(accounts.resolve(any())).thenReturn(cashier);
        assertThatThrownBy(()->checkout(r)).hasMessageContaining("403");
        overridePermissions.setUser(null,userId,true);
        var receipt=checkout(r);
        assertThat(receipt.getGrandTotal()).isEqualByComparingTo("5000");
        var audit=pos.getReceiptByNo(receipt.getReceiptNo(),AuthenticatedUserInfo.builder().shopId(10L).build()).getItems().getFirst();
        assertThat(audit.getPriceOverrideUserId()).isEqualTo(userId);
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("0.50");
        var staffPrincipal=new com.binhlaig.pos.auth.AccountPrincipal(com.binhlaig.pos.auth.AccountPrincipal.AccountType.STAFF,userId,10L,UUID.randomUUID());
        when(accounts.resolve(any())).thenReturn(new com.binhlaig.pos.auth.AccountContextService.Context(staffPrincipal,context(10L).shop(),null,"Different staff","STAFF"));
        assertThatThrownBy(()->checkout(totalSale(p,"5000"))).hasMessageContaining("403");
        when(accounts.resolve(any())).thenReturn(cashier);
        overridePermissions.setUser(null,userId,false);
        assertThat(checkout(r).getId()).isEqualTo(receipt.getId());
        assertThatThrownBy(()->checkout(totalSale(p,"5000"))).hasMessageContaining("403");
        assertThat(movements.findAll().stream().filter(m->m.getProductId().equals(p.getId())&&m.getOperation().equals("SALE")).count()).isEqualTo(1);
    }
    private AuthenticatedUserInfo voidActor() {
        return AuthenticatedUserInfo.builder().shopId(10L).userId(1L).role("ADMIN").build();
    }
    @Test void concurrentVoidRestoresFractionalAggregatedStockExactlyOnceAndBlocksCheckoutReplay() throws Exception {
        Product p=weightProduct("20.00");
        var request=weightSale(p,"0.50");
        request.setItems(List.of(request.getItems().getFirst(),ReceiptItemRequest.builder()
                .productId(p.getId().toString()).qty(new BigDecimal("0.10")).build()));
        var receipt=checkout(request);
        try(ExecutorService pool=Executors.newFixedThreadPool(2)) {
            CountDownLatch go=new CountDownLatch(1);
            Callable<String> task=()->{go.await();return pos.voidReceipt(receipt.getReceiptNo(),voidActor()).getStatus();};
            var a=pool.submit(task);var b=pool.submit(task);go.countDown();
            assertThat(a.get(20,TimeUnit.SECONDS)).isEqualTo("VOIDED");
            assertThat(b.get(20,TimeUnit.SECONDS)).isEqualTo("VOIDED");
        }
        var stored=products.findById(p.getId()).orElseThrow();
        assertThat(stored.getProductQuantityAmount()).isEqualByComparingTo("20");
        assertThat(stored.getSoldQuantity()).isZero();
        assertThat(stored.getTotalStock()).isEqualByComparingTo("20");
        var reversals=movements.findAll().stream().filter(m->m.getProductId().equals(p.getId()) && m.getOperation().equals("SALE_REVERSAL")).toList();
        assertThat(reversals).hasSize(1);
        assertThat(reversals.getFirst().getQuantityDelta()).isEqualByComparingTo("0.60");
        assertThatThrownBy(()->checkout(request)).hasMessageContaining("voided receipt");
        assertThat(requests.findByShopIdAndRequestKey(10L,request.getRequestId())).isPresent();
        var history=pos.getReceiptByNo(receipt.getReceiptNo(),voidActor());
        assertThat(history.getStatus()).isEqualTo("VOIDED");
        assertThat(history.getVoidedByUserId()).isEqualTo(1L);
        assertThat(history.getItems()).hasSize(2);
    }
    @Test void missingProductRollsBackVoidWithoutTouchingOtherStock() {
        Product p=weightProduct("20"); var request=weightSale(p,"0.50");var result=checkout(request);
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            var receipt=receipts.findForVoid(result.getReceiptNo(),10L).orElseThrow();
            receipt.addItem(com.binhlaig.pos.receipt.entity.PosReceiptItem.builder().productId("999999999")
                    .productName("Missing legacy product").qty(BigDecimal.ONE).build());
            receipts.saveAndFlush(receipt);
        });
        assertThatThrownBy(()->pos.voidReceipt(result.getReceiptNo(),voidActor())).hasMessageContaining("no longer exists");
        assertThat(products.findById(p.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("19.50");
        assertThat(receipts.findById(result.getId()).orElseThrow().getStatus()).isEqualTo("COMPLETED");
        assertThat(movements.findAll().stream().filter(m->m.getReference().equals("VOID:"+result.getReceiptNo()))).isEmpty();
    }

    @Test void secondItemReversalFailureRollsBackFirstProductMovementAndReceipt() {
        Product first=weightProduct("20"); Product second=weightProduct("20");
        var request=weightSale(first,"0.50");
        request.setItems(List.of(request.getItems().getFirst(),ReceiptItemRequest.builder()
                .productId(second.getId().toString()).qty(new BigDecimal("0.50")).build()));
        var receipt=checkout(request);
        // Simulate legacy/inconsistent sold counters on the second product.
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            var p=products.findByIdAndShopIdForUpdate(second.getId(),10L).orElseThrow();
            p.setSoldQuantity(BigDecimal.ZERO);p.setStockCorrection(new BigDecimal("-0.50"));
            products.saveAndFlush(p);
        });
        assertThatThrownBy(()->pos.voidReceipt(receipt.getReceiptNo(),voidActor())).hasMessageContaining("inconsistent");
        assertThat(products.findById(first.getId()).orElseThrow().getProductQuantityAmount()).isEqualByComparingTo("19.50");
        assertThat(products.findById(first.getId()).orElseThrow().getSoldQuantity()).isEqualByComparingTo("0.50");
        assertThat(receipts.findById(receipt.getId()).orElseThrow().getStatus()).isEqualTo("COMPLETED");
        assertThat(movements.findAll().stream().filter(m->m.getReference().equals("VOID:"+receipt.getReceiptNo()))).isEmpty();
    }

    private com.binhlaig.pos.auth.AccountContextService.Context context(Long shopId) {
        return new com.binhlaig.pos.auth.AccountContextService.Context(
                new com.binhlaig.pos.auth.AccountPrincipal(com.binhlaig.pos.auth.AccountPrincipal.AccountType.USER,1L,shopId,java.util.UUID.randomUUID()),
                com.binhlaig.pos.admin.Shop.builder().id(shopId).shopCode("TEST").businessType("SUPERMARKET").build(),"stock-test","stock-test","ADMIN");
    }}
