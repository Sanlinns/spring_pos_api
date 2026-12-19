package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.awt.image.BufferedImage;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.binhlaig.pos.face.model.*;

/** Actual licensed YuNet/SFace ONNX CPU inference on synthetic, non-biometric pixels. No PAD claim. */
class OpenCvFaceModelsTest {
    @Test @EnabledIfEnvironmentVariable(named="FACE_REAL_MODELS_TEST",matches="true")
    void actualModelSchemasAndSyntheticCpuInference() {
        var properties=new FaceProperties();properties.setAuthEnabled(true);
        try(var models=new FaceModelService(properties)) {
            models.initialize();var adapter=new OpenCvFaceModels(models);
            assertThat(adapter.ready()).isTrue();
            assertThat(models.inferenceReady(FaceModelType.FACE_DETECTION)).isTrue();
            assertThat(models.inferenceReady(FaceModelType.FACE_EMBEDDING)).isTrue();
            assertThat(models.readiness().detectionModel()).isEqualTo(FaceModelStatus.NOT_VALIDATED);
            assertThat(models.readiness().embeddingModel()).isEqualTo(FaceModelStatus.NOT_VALIDATED);
            var pad=new com.binhlaig.pos.face.config.FaceConfiguration().faceLivenessService(properties);
            var availability=new FaceAvailability(properties,models,pad,new FaceTemplateCipher(properties,""));
            assertThatThrownBy(()->availability.require(true)).isInstanceOfSatisfying(FaceException.class,
                    ex->assertThat(ex.getCode()).isEqualTo(FaceErrorCode.FACE_LIVENESS_UNAVAILABLE));
            var image=new BufferedImage(640,640,BufferedImage.TYPE_INT_RGB);
            try {
                assertThatThrownBy(()->adapter.detectExactlyOne(image)).isInstanceOfSatisfying(FaceException.class,
                        ex->assertThat(ex.getCode()).isEqualTo(FaceErrorCode.FACE_NOT_DETECTED));
                var points=List.of(new FaceDetectionService.Point(38.2946,51.6963),new FaceDetectionService.Point(73.5318,51.5014),
                        new FaceDetectionService.Point(56.0252,71.7366),new FaceDetectionService.Point(41.5493,92.3655),new FaceDetectionService.Point(70.7299,92.2041));
                try(var embedding=adapter.generate(image,new FaceDetectionService.Detection(0,0,112,112,points,new FaceDetectionService.Quality(true,List.of())))) {
                    assertThat(embedding.values()).hasSize(128);
                    assertThat(FaceWorkflow.cosine(embedding.values(),embedding.values())).isCloseTo(1,within(1e-6));
                    assertThat(embedding.modelVersion()).isEqualTo(OpenCvFaceModels.VERSION);
                }
            } finally {image.flush();}
        }
    }
    @Test void similarityAlignmentPreservesIdentityCoordinatesAndRgbChannels() {
        var image=new BufferedImage(112,112,BufferedImage.TYPE_INT_RGB);
        image.setRGB(50,50,0x123456);
        var points=List.of(new FaceDetectionService.Point(38.2946,51.6963),new FaceDetectionService.Point(73.5318,51.5014),
                new FaceDetectionService.Point(56.0252,71.7366),new FaceDetectionService.Point(41.5493,92.3655),new FaceDetectionService.Point(70.7299,92.2041));
        float[] data=OpenCvFaceModels.alignedRgb(image,points);
        assertThat(data[50*112+50]).isCloseTo(0x12,within(.001f));
        assertThat(data[112*112+50*112+50]).isCloseTo(0x34,within(.001f));
        assertThat(data[2*112*112+50*112+50]).isCloseTo(0x56,within(.001f));image.flush();Arrays.fill(data,0);
    }

    @Test void syntheticYuNetHeadsDecodeOneFaceAndRejectMultipleFacesAfterNms() {
        var models=mock(FaceModelService.class);
        Map<String,List<Long>> outputs=new HashMap<>();
        for(int stride:new int[]{8,16,32}) for(var head:Map.of("cls",1L,"obj",1L,"bbox",4L,"kps",10L).entrySet())
            outputs.put(head.getKey()+"_"+stride,List.of(1L,(long)(640/stride)*(640/stride),head.getValue()));
        when(models.metadata(FaceModelType.FACE_DETECTION)).thenReturn(Optional.of(new FaceModelMetadata(OpenCvFaceModels.YUNET_SHA,
                Map.of("input",List.of(1L,3L,640L,640L)),outputs,false)));
        when(models.infer(eq(FaceModelType.FACE_DETECTION),anyMap(),anyMap())).thenAnswer(call->heads(1));
        var adapter=new OpenCvFaceModels(models);var image=new BufferedImage(640,640,BufferedImage.TYPE_INT_RGB);
        try {
            var face=adapter.detectExactlyOne(image);assertThat(face.width()).isBetween(99,101);assertThat(face.landmarks()).hasSize(5);
            when(models.infer(eq(FaceModelType.FACE_DETECTION),anyMap(),anyMap())).thenAnswer(call->heads(2));
            assertThatThrownBy(()->adapter.detectExactlyOne(image)).isInstanceOfSatisfying(FaceException.class,
                    ex->assertThat(ex.getCode()).isEqualTo(FaceErrorCode.FACE_MULTIPLE_DETECTED));
        } finally {image.flush();}
    }
    static Map<String,float[]> heads(int faces) {
        Map<String,float[]> output=new HashMap<>();
        for(int stride:new int[]{8,16,32}) for(var head:Map.of("cls",1,"obj",1,"bbox",4,"kps",10).entrySet())
            output.put(head.getKey()+"_"+stride,new float[(640/stride)*(640/stride)*head.getValue()]);
        for(int k=0;k<faces;k++) {
            int grid=20+k*30,index=grid*80+grid;
            output.get("cls_8")[index]=1;output.get("obj_8")[index]=1;
            output.get("bbox_8")[index*4+2]=(float)Math.log(100.0/8);output.get("bbox_8")[index*4+3]=(float)Math.log(100.0/8);
            for(int j=0;j<5;j++){output.get("kps_8")[index*10+j*2]=(j-2)*.5f;output.get("kps_8")[index*10+j*2+1]=(j-2)*.5f;}
        }
        return output;
    }
}
