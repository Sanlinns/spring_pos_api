package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.face.model.FaceModelType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.awt.image.BufferedImage;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AntiSpoofMn3Test {
    private FaceDetectionService.Detection box(int x,int width){
        return new FaceDetectionService.Detection(x,0,width,128,List.of(),new FaceDetectionService.Quality(true,List.of()));
    }
    @Test void originalOnnxUsesNormalizedRgbPlanesAndRejectsInvalidCrop(){
        var image=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<128;y++)for(int x=0;x<128;x++)image.setRGB(x,y,0xff8040);
        var pixels=AntiSpoofMn3.preprocess(image,box(0,128));
        assertThat(pixels[0]).isCloseTo((float)((255-151.2405)/63.0105),within(1e-6f));
        assertThat(pixels[128*128]).isCloseTo((float)((128-119.5950)/56.4570),within(1e-6f));
        assertThat(pixels[2*128*128]).isCloseTo((float)((64-107.8395)/55.0035),within(1e-6f));
        assertThatThrownBy(()->AntiSpoofMn3.preprocess(image,box(-1,128))).isInstanceOf(FaceException.class);
        assertThatThrownBy(()->AntiSpoofMn3.preprocess(image,box(1,128))).isInstanceOf(FaceException.class);
    }
    @Test void outputIsAlreadyProbabilitiesWithRealFirst(){
        assertThat(AntiSpoofMn3.realProbability(new float[]{.8f,.2f})).isCloseTo(.8,within(1e-6));
        for(float[] invalid:new float[][]{{Float.NaN,0},{Float.POSITIVE_INFINITY,0},{-1,2},{1,1},{0},{2,-1}})
            assertThatThrownBy(()->AntiSpoofMn3.realProbability(invalid)).isInstanceOf(FaceException.class);
    }
    @Test void missingCaptureProviderNeverEnablesLiveness(){
        var p=new FaceProperties();p.setAuthEnabled(true);
        var models=mock(FaceModelService.class);when(models.biometricReady(FaceModelType.FACE_LIVENESS)).thenReturn(true);
        p.setLivenessThreshold(.9);p.setLivenessCalibrationId("test");p.setLivenessCalibrationModelVersion(AntiSpoofMn3.VERSION);
        var service=new OnnxFaceLivenessService(p,models,null);
        assertThat(service.available()).isFalse();
        assertThatThrownBy(()->service.requireLivePresentation(null,"challenge")).isInstanceOf(FaceException.class);
        assertThatThrownBy(()->service.requireLivePresentation(null,null,"evidence")).isInstanceOf(FaceException.class);
    }
    @Test @EnabledIfEnvironmentVariable(named="FACE_REAL_MODELS_TEST",matches="true")
    void actualOnnxCpuProbeDoesNotGrantBiometricApproval(){
        var p=new FaceProperties();p.setAuthEnabled(true);
        try(var models=new FaceModelService(p)){
            models.initialize();
            assertThat(models.inferenceReady(FaceModelType.FACE_LIVENESS)).isTrue();
            assertThat(models.biometricReady(FaceModelType.FACE_LIVENESS)).isFalse();
            var image=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);
            assertThat(new AntiSpoofMn3(models).evaluate(image,box(0,128))).isBetween(0.0,1.0);
            assertThat(models.readiness().available()).isFalse();
        }
    }
}
