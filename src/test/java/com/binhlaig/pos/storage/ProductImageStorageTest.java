package com.binhlaig.pos.storage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.file.*;
import java.util.Base64;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import static org.assertj.core.api.Assertions.*;

class ProductImageStorageTest {
    @TempDir Path root;
    byte[] png() throws Exception { var out=new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",out); return out.toByteArray(); }
    @Test void safeNamesAreGeneratedAndContentMustMatchMimeAndExtension() throws Exception {
        var storage=new FileStorageService(root.toString());
        String path=storage.saveProductImage(new MockMultipartFile("image","../../escape.png","image/png",png()));
        assertThat(path).matches("/uploads/products/[0-9a-f-]+\\.png");
        assertThat(Files.exists(root.resolve(path.substring("/uploads/".length())))).isTrue();
        assertThatThrownBy(()->storage.saveProductImage(new MockMultipartFile("image","fake.jpg","image/jpeg",png()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->storage.saveProductImage(new MockMultipartFile("image","fake.png","image/png","not image".getBytes()))).isInstanceOf(IllegalArgumentException.class);
        assertThat(storage.deleteFile("/uploads/../outside.png")).isFalse(); assertThat(storage.deleteFile("https://example.com/image.png")).isFalse();
    }
    @Test void webpMustDecodeInsteadOfOnlyMatchingTwelveByteMagic() throws Exception {
        var storage=new FileStorageService(root.toString());
        assertThatThrownBy(()->storage.saveProductImage(new MockMultipartFile("image","fake.webp","image/webp","RIFFxxxxWEBP".getBytes())))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] actual=Base64.getDecoder().decode("UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAfQ//73v/+BiOh/AAA=");
        assertThat(storage.saveProductImage(new MockMultipartFile("image","tiny.webp","image/webp",actual))).endsWith(".webp");
    }
    @Test void optionalImagesAndSizeLimitsArePreserved() throws Exception {
        var storage=new FileStorageService(root.toString()); assertThat(storage.saveProductImage(null)).isNull();
        assertThatThrownBy(()->storage.saveProductImage(new MockMultipartFile("image","big.png","image/png",new byte[5*1024*1024+1])))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->storage.saveProductImage(new MockMultipartFile("image","bad.svg","image/svg+xml",png())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
