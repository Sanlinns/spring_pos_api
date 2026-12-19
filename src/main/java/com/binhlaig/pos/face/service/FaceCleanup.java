package com.binhlaig.pos.face.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class FaceCleanup {
    private final FaceStore store;
    public FaceCleanup(FaceStore store){this.store=store;}
    @Scheduled(fixedDelay=900000,initialDelay=900000)
    public void cleanup() {
        try{store.cleanup();}catch(org.springframework.dao.DataAccessException ignored){/* Optional face storage cannot disable POS. */}
    }
}
