package com.binhlaig.pos.modules.productmaster;
import com.binhlaig.pos.modules.productcategory.CatalogException;
import com.binhlaig.pos.storage.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;

@Service @RequiredArgsConstructor @Slf4j
public class CatalogImages {
    private final FileStorageService storage;
    public String save(MultipartFile image) {
        if(image==null || image.isEmpty()) return null;
        final String path;
        try { path=storage.saveProductImage(image); }
        catch(IllegalArgumentException ex) { throw CatalogException.invalid("INVALID_PRODUCT_IMAGE","Invalid image: use a supported valid image of at most 5 MB"); }
        catch(IOException ex) { throw new CatalogException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"IMAGE_STORAGE_UNAVAILABLE","Image could not be stored"); }
        if(TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if(status!=STATUS_COMMITTED) try { storage.deleteFile(path); }
                    catch(IOException ex) { log.warn("Unable to remove uncommitted catalog upload"); }
                }
            });
        // Old files are retained: a product snapshot may still reference them.
        return path;
    }
}
