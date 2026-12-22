package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.exception.FaceException;
import java.awt.image.BufferedImage;
import java.util.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;
import static com.binhlaig.pos.face.model.FaceModelType.FACE_LIVENESS;

/** Original Open Model Zoo ONNX contract, not the BGR OpenVINO IR contract. */
public final class AntiSpoofMn3 {
    public static final String SHA256="c4c99af04603b62d7e44f6f4daeb33e0daeccc696008c0b1d62f6f5cebbb3262";
    public static final String VERSION="anti-spoof-mn3:"+SHA256+":rgb-face-crop-v1";
    private static final double[] MEAN={151.2405,119.5950,107.8395};
    private static final double[] SCALE={63.0105,56.4570,55.0035};
    private final FaceModelService models;
    public AntiSpoofMn3(FaceModelService models){this.models=models;}
    private void schema(){
        models.requireModel(FACE_LIVENESS);
        var m=models.metadata(FACE_LIVENESS).orElseThrow(()->new FaceException(FACE_SERVICE_UNAVAILABLE));
        if(!SHA256.equals(m.sha256()) || !m.inputs().equals(Map.of("actual_input_1",List.of(1L,3L,128L,128L)))
                || !m.outputs().equals(Map.of("output1",List.of(1L,2L))))
            throw new FaceException(FACE_MODEL_INCOMPATIBLE);
    }
    void validateInference(){
        var image=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);
        try{evaluate(image,new FaceDetectionService.Detection(0,0,128,128,List.of(),new FaceDetectionService.Quality(true,List.of())));}
        finally{image.flush();}
    }
    /** Internal PAD measurement only; a score never establishes camera provenance. */
    double evaluate(BufferedImage image,FaceDetectionService.Detection face){
        schema();
        float[] input=preprocess(image,face);
        Map<String,float[]> output=null;
        try{
            output=models.infer(FACE_LIVENESS,Map.of("actual_input_1",input),Map.of("actual_input_1",new long[]{1,3,128,128}));
            if(!output.keySet().equals(Set.of("output1")))throw new FaceException(FACE_MODEL_INCOMPATIBLE);
            return realProbability(output.get("output1"));
        }finally{Arrays.fill(input,0);if(output!=null)output.values().forEach(v->Arrays.fill(v,0));}
    }
    static double realProbability(float[] p){
        if(p==null || p.length!=2)throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        if(!Float.isFinite(p[0]) || !Float.isFinite(p[1]) || p[0]<0 || p[0]>1 || p[1]<0 || p[1]>1
                || Math.abs((double)p[0]+p[1]-1)>1e-4)throw new FaceException(FACE_MODEL_INVALID);
        // Graph already includes softmax. Do not apply it again or interpret these as logits.
        return p[0];
    }
    static float[] preprocess(BufferedImage image,FaceDetectionService.Detection f){
        if(image==null || f==null || f.quality()==null || !f.quality().acceptable() || f.x()<0 || f.y()<0
                || f.width()<=0 || f.height()<=0 || (long)f.x()+f.width()>image.getWidth()
                || (long)f.y()+f.height()>image.getHeight())throw new FaceException(FACE_QUALITY_LOW);
        float[] data=new float[3*128*128];
        for(int y=0;y<128;y++)for(int x=0;x<128;x++){
            double sx=Math.clamp((x+.5)*f.width()/128-.5,0,f.width()-1);
            double sy=Math.clamp((y+.5)*f.height()/128-.5,0,f.height()-1);
            int ix=(int)sx,iy=(int)sy;double fx=sx-ix,fy=sy-iy;
            for(int c=0;c<3;c++){
                double value=0;
                for(int j=0;j<2;j++)for(int i=0;i<2;i++){
                    int rgb=image.getRGB(f.x()+Math.min(ix+i,f.width()-1),f.y()+Math.min(iy+j,f.height()-1));
                    value+=((rgb>>(16-8*c))&255)*(i==0?1-fx:fx)*(j==0?1-fy:fy);
                }
                data[c*128*128+y*128+x]=(float)((value-MEAN[c])/SCALE[c]);
            }
        }
        return data;
    }
}
