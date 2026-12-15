package com.binhlaig.pos.modules.productmaster;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.modules.product.*;
import com.binhlaig.pos.modules.product.dto.ProductResponse;
import com.binhlaig.pos.modules.productcategory.*;
import com.binhlaig.pos.modules.productcategory.dto.*;
import com.binhlaig.pos.modules.productmaster.dto.*;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.storage.FileStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.*;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="CATALOG_TEST_URL",matches="jdbc:postgresql://.*")
@ActiveProfiles("catalog-test")
@SpringBootTest(classes=CatalogPostgresTest.Config.class,properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.username=postgres","spring.datasource.password=","spring.jpa.open-in-view=false"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CatalogPostgresTest {
    static final Path imagesRoot=createImageRoot();
    static Path createImageRoot() { try { return Files.createTempDirectory(Path.of("target"),"catalog-images-").toAbsolutePath(); } catch(IOException ex) { throw new UncheckedIOException(ex); } }
    @Configuration(proxyBeanMethods=false) @Profile("catalog-test")
    @EnableAutoConfiguration(exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
    @EntityScan(basePackageClasses={Product.class,Shop.class,com.binhlaig.pos.user.User.class,ProductCategory.class,ProductMaster.class})
    @EnableJpaRepositories(basePackageClasses={ProductRepository.class,ShopRepository.class,ProductCategoryRepository.class,ProductMasterRepository.class})
    @Import({ProductService.class,StockService.class,StockRequestService.class,CatalogAccess.class,ProductCategoryService.class,ProductMasterService.class,CatalogImages.class,FileStorageService.class})
    static class Config {}
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        String url=System.getenv("CATALOG_TEST_URL");
        if(!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/catalog_test")) throw new IllegalArgumentException("Dedicated local catalog_test database required");
        r.add("spring.datasource.url",()->url);
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("CATALOG_TEST_PASSWORD",""));
        r.add("app.upload.dir",()->imagesRoot.toString());
    }
    @Autowired ProductCategoryService categories;
    @Autowired ProductMasterService masters;
    @Autowired ProductService products;
    @Autowired ProductRepository productRepo;
    @Autowired JdbcTemplate db;
    @MockitoSpyBean StockService stock;
    @MockitoBean AccountContextService accounts;
    @MockitoBean PlanLimitService plans;
    @MockitoBean ShopFeatureService features;
    @MockitoBean com.binhlaig.pos.factory.stock.FactoryStockService factory;
    Authentication owner,other,staff;
    @BeforeAll void migration() throws Exception {
        db.execute("drop table if exists product_masters,product_categories cascade");
        db.execute("alter table products drop column product_master_id");
        db.execute(Files.readString(Path.of("src/main/resources/db/migration/V72__product_category_and_master.sql")));
    }
    @BeforeEach void fixture() {
        db.execute("truncate products,product_masters,product_categories,stock_movements,stock_requests,users,shops restart identity cascade");
        db.update("insert into shops(id,shop_code,shop_name,business_type,status,subscription_plan,region,timezone,created_at) values(10,'S10','Shop','SUPERMARKET','ACTIVE','TRIAL','MYANMAR','Asia/Yangon',now()),(20,'S20','Other','FACTORY','ACTIVE','TRIAL','JAPAN','Asia/Tokyo',now())");
        db.update("insert into users(id,username,password_hash,roles,shop_id,business_type) values(1,'owner','test','ADMIN',10,'SUPERMARKET'),(2,'other','test','ADMIN',20,'FACTORY')");
        owner=auth(1,10); other=auth(2,20); staff=auth(3,10);
        when(accounts.requireOwner(any())).thenAnswer(i->{
            Authentication auth=i.getArgument(0);
            if(auth==staff) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
            var p=AccountPrincipal.require(auth);
            return new AccountContextService.Context(p,Shop.builder().id(p.shopId()).shopCode("S"+p.shopId()).businessType("SUPERMARKET").build(),"owner","Owner","ADMIN");
        });
        when(accounts.resolve(any())).thenAnswer(i->accounts.requireOwner(i.getArgument(0)));
        SecurityContextHolder.getContext().setAuthentication(owner);
    }
    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }
    Authentication auth(long user,long shop) { return new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,user,shop,UUID.randomUUID()),null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))); }
    ProductCategoryResponse category(Authentication a,String code,String name) { return categories.create(a,new ProductCategoryCreateRequest(code,name,null,null)); }
    ProductCategoryResponse category() { return category(owner," vegetable ","ဟင်းသီးဟင်းရွက်"); }
    ProductMasterResponse master(long category,String name,String unit,MockMultipartFile image) { return masters.create(owner,new ProductMasterCreateRequest(name,category,unit,ProductType.FOOD,null,image)); }
    ProductResponse product(String sku,Long master,MockMultipartFile image) throws Exception {
        return products.create(sku,null,new BigDecimal("19500"),BigDecimal.ZERO,"BC-"+sku,null,null,null,BigDecimal.ZERO,"Retail note",image,
                null,null,null,null,999L,null,null,null,master);
    }
    MockMultipartFile png() throws IOException {
        var bytes=new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",bytes);
        return new MockMultipartFile("image","onion.png","image/png",bytes.toByteArray());
    }
    long fileCount() throws IOException { try(var files=Files.walk(imagesRoot)) { return files.filter(Files::isRegularFile).count(); } }
    Path file(String url) { return imagesRoot.resolve(url.substring("/uploads/".length())); }

    @Test void categoriesSupportUnicodePaginationNormalizationAndShopIsolation() {
        var c=category(); assertThat(c.code()).isEqualTo("VEGETABLE"); assertThat(c.active()).isTrue();
        category(owner,"FRUIT","သစ်သီး");
        assertThat(categories.list(owner,0,1,"",true).getTotalPages()).isEqualTo(2);
        assertThat(categories.list(owner,0,20,"ဟင်း",true).getContent()).extracting(ProductCategoryResponse::id).containsExactly(c.id());
        assertThatThrownBy(()->category(owner," vegetable ","Another")).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->category(owner,"ANOTHER"," ဟင်းသီးဟင်းရွက် ")).isInstanceOf(CatalogException.class);
        assertThat(category(other,"vegetable","ဟင်းသီးဟင်းရွက်").shopId()).isEqualTo(20);
        assertThatThrownBy(()->categories.get(other,c.id())).isInstanceOfSatisfying(CatalogException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(()->categories.create(staff,new ProductCategoryCreateRequest("X","X",null,null))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(features,atLeastOnce()).requireFeature(10L,FeatureKey.PRODUCTS);
        verify(plans,atLeastOnce()).assertShopCanUsePos(10L);
    }
    @Test void categoryCodeAndDeactivationPoliciesCoverAllMutationRoutes() {
        var c=category(); var m=master(c.id(),"ကြက်သွန်နီ","ပိဿာ",null);
        assertThatThrownBy(()->categories.availability(owner,c.id(),false)).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->categories.update(owner,c.id(),new ProductCategoryUpdateRequest("NEW","Vegetables",null,null))).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->categories.update(owner,c.id(),new ProductCategoryUpdateRequest(null,"Vegetables",null,false))).isInstanceOf(CatalogException.class);
        masters.availability(owner,m.id(),false);
        assertThat(categories.availability(owner,c.id(),false).active()).isFalse();
        assertThatThrownBy(()->masters.availability(owner,m.id(),true)).isInstanceOf(CatalogException.class);
        assertThat(categories.availability(owner,c.id(),true).active()).isTrue();
        assertThat(masters.availability(owner,m.id(),true).active()).isTrue();
        assertThat(categories.update(owner,c.id(),new ProductCategoryUpdateRequest(null,"Vegetables","Updated",null)).description()).isEqualTo("Updated");
    }
    @Test void masterDefinitionsSearchAndValidationNeverCreateStock() {
        var c=category(); var m=master(c.id()," ကြက်သွန်နီ "," ပိဿာ ",null);
        assertThat(m.productName()).isEqualTo("ကြက်သွန်နီ"); assertThat(m.unit()).isEqualTo("ပိဿာ"); assertThat(m.imagePath()).isNull();
        assertThatThrownBy(()->master(c.id(),"ကြက်သွန်နီ","ပိဿာ",null)).isInstanceOf(CatalogException.class);
        master(c.id(),"ကြက်သွန်နီ","pack",null);
        var second=category(owner,"FRUIT","Fruit"); master(second.id(),"ကြက်သွန်နီ","ပိဿာ",null);
        assertThat(masters.list(owner,0,1,"ဟင်း",null,true).getTotalElements()).isEqualTo(2);
        assertThat(masters.list(owner,0,20,"ကြက်",c.id(),true).getTotalElements()).isEqualTo(2);
        assertThatThrownBy(()->masters.get(other,m.id())).isInstanceOf(CatalogException.class);
        var foreign=category(other,"OTHER","Other");
        assertThatThrownBy(()->master(foreign.id(),"X","viss",null)).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->master(99999,"X","viss",null)).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->master(c.id(),"X"," ",null)).isInstanceOf(CatalogException.class);
        assertThat(db.queryForObject("select count(*) from products",Long.class)).isZero();
        assertThat(db.queryForObject("select count(*) from stock_movements",Long.class)).isZero();
        verifyNoInteractions(stock);
    }
    @Test void inactiveCategoriesAndMastersCannotBeSelectedOrCreateNewInventory() throws Exception {
        var c=category(); var m=master(c.id(),"Onions","viss",null);
        masters.availability(owner,m.id(),false); categories.availability(owner,c.id(),false);
        assertThat(masters.list(owner,0,20,"",null,true).getTotalElements()).isZero();
        assertThatThrownBy(()->product("P1",m.id(),null)).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->master(c.id(),"New","viss",null)).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->product("P2",99999L,null)).isInstanceOf(CatalogException.class);
        SecurityContextHolder.getContext().setAuthentication(other);
        assertThatThrownBy(()->product("P3",m.id(),null)).isInstanceOf(CatalogException.class);
    }
    @Test void productSnapshotsInheritImagePreserveLegacyFieldsAndSurviveMasterChanges() throws Exception {
        var c=category(); var m=master(c.id(),"ကြက်သွန်နီ","ပိဿာ",png());
        long files=fileCount(); var p=product("ONION-1",m.id(),null);
        assertThat(fileCount()).isEqualTo(files); assertThat(p.image_path()).isEqualTo(m.imagePath());
        assertThat(p.productMasterId()).isEqualTo(m.id()); assertThat(p.product_name()).isEqualTo(m.productName());
        assertThat(p.category()).isEqualTo(c.code()); assertThat(p.unit()).isEqualTo(m.unit()); assertThat(p.product_type()).isEqualTo(ProductType.FOOD);
        assertThat(p.product_quantity_amount()).isZero(); assertThat(p.openingBalance()).isZero(); assertThat(p.product_price()).isEqualByComparingTo("19500");
        assertThat(productRepo.findById(p.id()).orElseThrow().getName()).isEqualTo(m.productName());
        assertThat(productRepo.findById(p.id()).orElseThrow().getAverageInventoryCost()).isNull();
        verify(stock,times(1)).initialize(any()); verify(stock,times(1)).recordOpening(any());
        var updated=masters.update(owner,m.id(),new ProductMasterUpdateRequest("New name",c.id(),"pack",ProductType.OTHER,"Changed",png(),false,m.version()));
        var unchanged=products.getById(p.id());
        assertThat(unchanged.product_name()).isEqualTo(m.productName()); assertThat(unchanged.unit()).isEqualTo(m.unit());
        assertThat(unchanged.image_path()).isEqualTo(m.imagePath()); assertThat(Files.exists(file(m.imagePath()))).isTrue();
        assertThat(product("ONION-2",m.id(),null).unit()).isEqualTo("pack");
        assertThatThrownBy(()->masters.update(owner,m.id(),new ProductMasterUpdateRequest("Stale",c.id(),"pack",null,null,null,false,m.version())))
                .isInstanceOfSatisfying(CatalogException.class,e->assertThat(e.getCode()).isEqualTo("PRODUCT_MASTER_VERSION_CONFLICT"));
        products.update(p.id(),null,null,null,null,null,null,ProductType.FOOD,null,"Updated note",null);
        assertThat(products.getById(p.id()).productMasterId()).isEqualTo(m.id());
        masters.availability(owner,m.id(),false);
        assertThat(products.getById(p.id()).availableForSale()).isTrue();
        categories.availability(owner,c.id(),false);
        assertThat(products.getById(p.id()).availableForSale()).isTrue();
        products.delete(p.id()); assertThat(Files.exists(file(m.imagePath()))).isTrue(); assertThat(Files.exists(file(updated.imagePath()))).isTrue();
    }
    @Test void imageReplacementRemovalAndRollbackPreserveSharedFiles() throws Exception {
        var c=category(); var m=master(c.id(),"Onions","viss",png());
        var p=product("IMAGE-1",m.id(),png()); assertThat(p.image_path()).isNotEqualTo(m.imagePath());
        long before=fileCount();
        assertThatThrownBy(()->master(c.id(),"Onions","viss",png())).isInstanceOf(CatalogException.class);
        assertThat(fileCount()).isEqualTo(before);
        assertThatThrownBy(()->masters.update(owner,m.id(),new ProductMasterUpdateRequest("Onions",c.id(),"viss",null,null,png(),true,m.version())))
                .isInstanceOf(CatalogException.class);
        assertThat(fileCount()).isEqualTo(before);
        var removed=masters.update(owner,m.id(),new ProductMasterUpdateRequest("Onions",c.id(),"viss",null,null,null,true,m.version()));
        assertThat(removed.imagePath()).isNull(); assertThat(Files.exists(file(m.imagePath()))).isTrue();
        assertThat(products.getById(p.id()).image_path()).isEqualTo(p.image_path());
        assertThatThrownBy(()->master(c.id(),"Invalid","viss",new MockMultipartFile("image","fake.png","image/png","not an image".getBytes()))).isInstanceOf(CatalogException.class);
    }
    @Test void mismatchesDuplicatesAndPlanLimitsAreRejectedBeforeStockInitialization() throws Exception {
        var c=category(); var m=master(c.id(),"Onions","viss",null);
        assertThatThrownBy(()->products.create("BAD","Wrong",BigDecimal.ONE,BigDecimal.ZERO,null,null,null,null,null,null,null,
                null,null,null,null,null,null,null,null,m.id())).isInstanceOf(CatalogException.class);
        product("DUP",m.id(),null);
        assertThatThrownBy(()->product("DUP",m.id(),null)).isInstanceOf(CatalogException.class);
        assertThatThrownBy(()->products.create("OTHER",null,BigDecimal.ONE,BigDecimal.ZERO,"BC-DUP",null,null,null,null,null,null,
                null,null,null,null,null,null,null,null,m.id())).isInstanceOf(CatalogException.class);
        doThrow(new IllegalStateException("Plan limit reached")).when(plans).assertCanCreateProduct(10L);
        assertThatThrownBy(()->product("LIMIT",m.id(),null)).isInstanceOf(IllegalStateException.class);
        assertThat(db.queryForObject("select count(*) from products",Long.class)).isEqualTo(1);
        verify(stock,times(1)).initialize(any());
    }
    @Test void concurrentDuplicateDefinitionsAndDeactivationRemainConsistent() throws Exception {
        var c=category();
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            Callable<Boolean> create=()->{start.await();try { master(c.id(),"Concurrent","viss",null); return true; } catch(CatalogException ex) { return false; }};
            var first=pool.submit(create); var second=pool.submit(create); start.countDown();
            assertThat(List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
        assertThatThrownBy(()->categories.availability(owner,c.id(),false)).isInstanceOf(CatalogException.class);
        assertThat(masters.list(owner,0,20,"",null,true).getTotalElements()).isEqualTo(1);
    }
    @Test void masterCreationRacingCategoryDeactivationCannotLeaveActiveChildOfInactiveCategory() throws Exception {
        var c=category();
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            var create=pool.submit(()->{start.await();try { master(c.id(),"Racing","viss",null); return true; } catch(CatalogException ex) { return false; }});
            var deactivate=pool.submit(()->{start.await();try { categories.availability(owner,c.id(),false); return true; } catch(CatalogException ex) { return false; }});
            start.countDown();
            assertThat(List.of(create.get(15,TimeUnit.SECONDS),deactivate.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
        assertThat(db.queryForObject("select count(*) from product_masters m join product_categories c on c.id=m.category_id where m.active and not c.active",Long.class)).isZero();
    }
    @Test void masterBasedProductCreationRacingDeactivationHasOneConsistentSnapshot() throws Exception {
        var c=category(); var m=master(c.id(),"Onions","viss",null);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            var create=pool.submit(()->{
                start.await(); SecurityContextHolder.getContext().setAuthentication(owner);
                try { product("RACE",m.id(),null); return true; } catch(CatalogException ex) { return false; }
                finally { SecurityContextHolder.clearContext(); }
            });
            var deactivate=pool.submit(()->{start.await();return masters.availability(owner,m.id(),false);});
            start.countDown(); boolean created=create.get(15,TimeUnit.SECONDS); assertThat(deactivate.get(15,TimeUnit.SECONDS).active()).isFalse();
            assertThat(db.queryForObject("select count(*) from products",Long.class)).isEqualTo(created ? 1 : 0);
            assertThat(db.queryForObject("select count(*) from stock_movements",Long.class)).isEqualTo(created ? 1 : 0);
        }
    }
    @Test void unusedCategoryCodeCanChangeButLegacySnapshotCodesRemainStable() throws Exception {
        var c=category(); categories.update(owner,c.id(),new ProductCategoryUpdateRequest(" greens ","Greens",null,null));
        var p=products.create("LEGACY","Onions",BigDecimal.ONE,BigDecimal.ZERO,null,"greens","viss",ProductType.OTHER,
                null,null,null,null,null,null,null,null,null,null,null);
        assertThat(p.productMasterId()).isNull();
        assertThatThrownBy(()->categories.update(owner,c.id(),new ProductCategoryUpdateRequest("NEW","Greens",null,null))).isInstanceOf(CatalogException.class);
        assertThat(p.category()).isEqualTo("greens");
    }
    @Test void actualServiceResponseExamplesIncludeBothCreationModesAndStablePages() throws Exception {
        var c=category(); var m=master(c.id(),"ကြက်သွန်နီ","ပိဿာ",null); var p=product("ONION-RED",m.id(),null);
        var legacy=products.create("LEGACY","Legacy product",BigDecimal.ONE,BigDecimal.ZERO,null,"Vegetables","viss",ProductType.OTHER,
                null,null,null,null,null,null,null,null,null,null,null);
        var mapper=new ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var examples=mapper.createObjectNode(); examples.put("captureType","actual service responses from disposable catalog_test fixtures; not production or live JWT HTTP captures");
        examples.set("category",mapper.valueToTree(c)); examples.set("master",mapper.valueToTree(m));
        examples.set("masterBasedProduct",mapper.valueToTree(p)); examples.set("legacyProduct",mapper.valueToTree(legacy));
        examples.set("categoryPage",mapper.valueToTree(categories.list(owner,0,20,"",true)));
        examples.set("masterPage",mapper.valueToTree(masters.list(owner,0,20,"",null,true)));
        Files.writeString(Path.of("target/product-master-api-examples.json"),mapper.writerWithDefaultPrettyPrinter().writeValueAsString(examples)+"\n");
        assertThat(p.productMasterId()).isEqualTo(m.id()); assertThat(legacy.productMasterId()).isNull();
    }

    @Test void pyiMasterCreationInheritsUnitImageAndFractionalOpeningStock() throws Exception {
        var c=category();var m=master(c.id(),"Rice","pyi",null);
        var created=products.create("RICE-PYI",null,new BigDecimal("6000"),new BigDecimal("25.125"),
                null,null,null,null,BigDecimal.ZERO,null,null,null,null,null,null,null,null,null,null,m.id());
        assertThat(created.unit()).isEqualTo("pyi");assertThat(created.productMasterId()).isEqualTo(m.id());
        assertThat(created.product_quantity_amount()).isEqualByComparingTo("25.125");
        assertThat(created.openingBalance()).isEqualByComparingTo("25.125");
        assertThat(created.image_path()).isEqualTo(m.imagePath());assertThat(created.saleConversion()).isNull();
    }
}
