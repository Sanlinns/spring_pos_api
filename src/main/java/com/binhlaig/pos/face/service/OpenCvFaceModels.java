package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.face.model.*;

import java.awt.image.BufferedImage;
import java.util.*;

import static com.binhlaig.pos.face.exception.FaceErrorCode.*;
import static com.binhlaig.pos.face.model.FaceModelType.*;

/** Java CPU adapters for the exact licensed OpenCV Zoo FP32 artifacts. No OpenCV native dependency. */
public final class OpenCvFaceModels implements FaceDetectionService, FaceEmbeddingService {
    public static final String YUNET_SHA = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4";
    public static final String SFACE_SHA = "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79";
    public static final String VERSION = "sface-2021dec:" + SFACE_SHA + ":java-align-v1";
    private final FaceModelService models;

    public OpenCvFaceModels(FaceModelService models) { this.models = models; }

    public boolean ready() {
        try { schema(FACE_DETECTION, YUNET_SHA); schema(FACE_EMBEDDING, SFACE_SHA); return true; }
        catch (FaceException ex) { return false; }
    }

    /** Synthetic functional probe, never enrollment, PAD or biometric accuracy validation. */
    void validateInference(FaceModelType type) {
        if(type==FACE_LIVENESS) throw new FaceException(FACE_LIVENESS_UNAVAILABLE);
        var image=new BufferedImage(640,640,BufferedImage.TYPE_INT_RGB);
        try {
            if(type==FACE_DETECTION) {
                try {detectExactlyOne(image);throw new FaceException(FACE_MODEL_INVALID);}
                catch(FaceException ex){if(ex.getCode()!=FACE_NOT_DETECTED)throw ex;}
            } else {
                var points=List.of(new Point(38.2946,51.6963),new Point(73.5318,51.5014),new Point(56.0252,71.7366),
                        new Point(41.5493,92.3655),new Point(70.7299,92.2041));
                try(var embedding=generate(image,new Detection(0,0,112,112,points,new Quality(true,List.of())))) {
                    float[] values=embedding.values();
                    try {if(values.length!=128)throw new FaceException(FACE_MODEL_INCOMPATIBLE);}
                    finally {Arrays.fill(values,0);}
                }
            }
        } finally {image.flush();}
    }

    private FaceModelMetadata schema(FaceModelType type, String digest) {
        models.requireModel(type);
        var metadata = models.metadata(type).orElseThrow(() -> new FaceException(FACE_SERVICE_UNAVAILABLE));
        if (!digest.equals(metadata.sha256()) || metadata.inputs().size() != 1)
            throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        var input = metadata.inputs().values().iterator().next();
        int size = type == FACE_DETECTION ? 640 : 112;
        if (!input.equals(List.of(1L, 3L, (long) size, (long) size))) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        if (type == FACE_EMBEDDING && (metadata.outputs().size() != 1
                || !metadata.outputs().values().iterator().next().equals(List.of(1L, 128L))))
            throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        if (type == FACE_DETECTION) for (int stride : new int[]{8,16,32}) {
            long count = (long) (640 / stride) * (640 / stride);
            for (var head : Map.of("cls",1L,"obj",1L,"bbox",4L,"kps",10L).entrySet())
                if (!List.of(1L,count,head.getValue()).equals(metadata.outputs().get(head.getKey()+"_"+stride)))
                    throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        }
        return metadata;
    }

    @Override public Detection detectExactlyOne(BufferedImage image) {
        var metadata = schema(FACE_DETECTION, YUNET_SHA);
        if (image == null) throw new FaceException(FACE_IMAGE_EMPTY);
        // Isotropic resize plus zero right/bottom padding; preserve original aspect ratio.
        double scale = Math.min(640.0 / image.getWidth(), 640.0 / image.getHeight());
        int width = Math.max(1, (int) Math.round(image.getWidth()*scale));
        int height = Math.max(1, (int) Math.round(image.getHeight()*scale));
        float[] pixels = new float[3*640*640];
        Map<String,float[]> outputs;
        try {
            for (int y=0;y<height;y++) for (int x=0;x<width;x++) {
                double[] rgb = sample(image, (x+.5)/scale-.5, (y+.5)/scale-.5);
                int index=y*640+x;
                for (int c=0;c<3;c++) pixels[c*640*640+index]=(float) rgb[2-c]; // BGR, no normalization
            }
            String input=metadata.inputs().keySet().iterator().next();
            outputs=models.infer(FACE_DETECTION,Map.of(input,pixels),Map.of(input,new long[]{1,3,640,640}));
        } finally { Arrays.fill(pixels,0); }
        try {
            List<Candidate> candidates=new ArrayList<>();
            for (int stride : new int[]{8,16,32}) {
                float[] cls=outputs.get("cls_"+stride), obj=outputs.get("obj_"+stride);
                float[] boxes=outputs.get("bbox_"+stride), points=outputs.get("kps_"+stride);
                int grid=640/stride, count=grid*grid;
                if (cls==null || obj==null || boxes==null || points==null || cls.length!=count
                        || obj.length!=count || boxes.length!=count*4 || points.length!=count*10)
                    throw new FaceException(FACE_MODEL_INCOMPATIBLE);
                for(int i=0;i<count;i++) {
                    double score=Math.sqrt(Math.clamp(cls[i],0,1)*Math.clamp(obj[i],0,1));
                    // Detector proposal threshold, NOT an identity verification threshold.
                    if(score<.6) continue;
                    double cx=((i%grid)+boxes[i*4])*stride/scale;
                    double cy=((i/grid)+boxes[i*4+1])*stride/scale;
                    double w=Math.exp(boxes[i*4+2])*stride/scale, h=Math.exp(boxes[i*4+3])*stride/scale;
                    if(!Double.isFinite(w+h+cx+cy) || w<=0 || h<=0) throw new FaceException(FACE_MODEL_INVALID);
                    List<Point> landmarks=new ArrayList<>();
                    for(int j=0;j<5;j++) landmarks.add(new Point(((i%grid)+points[i*10+j*2])*stride/scale,
                            ((i/grid)+points[i*10+j*2+1])*stride/scale));
                    candidates.add(new Candidate(cx-w/2,cy-h/2,w,h,score,landmarks));
                }
            }
            candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
            List<Candidate> kept=new ArrayList<>();
            for(var candidate:candidates) if(kept.stream().noneMatch(other->iou(candidate,other)>.3)) kept.add(candidate);
            if(kept.isEmpty()) throw new FaceException(FACE_NOT_DETECTED);
            if(kept.size()!=1) throw new FaceException(FACE_MULTIPLE_DETECTED);
            Candidate face=kept.getFirst();
            // Conservative geometric quality gate; full tablet quality/PAD calibration remains required.
            if(face.w<80 || face.h<80 || face.x<0 || face.y<0 || face.x+face.w>image.getWidth()
                    || face.y+face.h>image.getHeight() || face.score<.9)
                throw new FaceException(FACE_QUALITY_LOW);
            for(var point:face.points) if(!Double.isFinite(point.x()+point.y()) || point.x()<0 || point.y()<0
                    || point.x()>=image.getWidth() || point.y()>=image.getHeight()) throw new FaceException(FACE_QUALITY_LOW);
            return new Detection((int)face.x,(int)face.y,(int)face.w,(int)face.h,face.points,new Quality(true,List.of()));
        } finally { outputs.values().forEach(array->Arrays.fill(array,0)); }
    }

    @Override public Embedding generate(BufferedImage image, Detection detection) {
        var metadata=schema(FACE_EMBEDDING,SFACE_SHA);
        if(image==null || detection==null || detection.landmarks().size()!=5 || !detection.quality().acceptable())
            throw new FaceException(FACE_QUALITY_LOW);
        float[] pixels=alignedRgb(image,detection.landmarks());
        Map<String,float[]> output=null;
        try {
            String input=metadata.inputs().keySet().iterator().next();
            output=models.infer(FACE_EMBEDDING,Map.of(input,pixels),Map.of(input,new long[]{1,3,112,112}));
            float[] vector=output.values().iterator().next();
            if(vector.length!=128) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
            double norm=0; for(float value:vector) { if(!Float.isFinite(value)) throw new FaceException(FACE_MODEL_INVALID); norm+=(double)value*value; }
            if(norm<1e-12) throw new FaceException(FACE_MODEL_INVALID);
            norm=Math.sqrt(norm); for(int i=0;i<vector.length;i++) vector[i]/=(float)norm;
            return new Embedding(VERSION,vector,128);
        } finally { Arrays.fill(pixels,0); if(output!=null) output.values().forEach(array->Arrays.fill(array,0)); }
    }

    static float[] alignedRgb(BufferedImage image,List<Point> source) {
        double[][] target={{38.2946,51.6963},{73.5318,51.5014},{56.0252,71.7366},{41.5493,92.3655},{70.7299,92.2041}};
        double sx=0,sy=0,tx=0,ty=0;
        for(int i=0;i<5;i++){sx+=source.get(i).x()/5; sy+=source.get(i).y()/5; tx+=target[i][0]/5; ty+=target[i][1]/5;}
        double aa=0,bb=0,den=0;
        for(int i=0;i<5;i++) {
            double x=source.get(i).x()-sx,y=source.get(i).y()-sy,u=target[i][0]-tx,v=target[i][1]-ty;
            aa+=x*u+y*v; bb+=x*v-y*u; den+=x*x+y*y;
        }
        if(!Double.isFinite(den+aa+bb) || den<1e-8) throw new FaceException(FACE_QUALITY_LOW);
        double a=aa/den,b=bb/den,dx=tx-a*sx+b*sy,dy=ty-b*sx-a*sy,det=a*a+b*b;
        if(!Double.isFinite(det) || det<1e-8) throw new FaceException(FACE_QUALITY_LOW);
        float[] rgb=new float[3*112*112];
        for(int y=0;y<112;y++) for(int x=0;x<112;x++) {
            double[] color=sample(image,(a*(x-dx)+b*(y-dy))/det,(-b*(x-dx)+a*(y-dy))/det);
            for(int c=0;c<3;c++) rgb[c*112*112+y*112+x]=(float)color[c];
        }
        return rgb;
    }

    private static double[] sample(BufferedImage image,double x,double y) {
        int left=(int)Math.floor(x),top=(int)Math.floor(y); double fx=x-left,fy=y-top;
        double[] result=new double[3];
        for(int j=0;j<2;j++) for(int i=0;i<2;i++) {
            int px=left+i,py=top+j;
            if(px<0 || py<0 || px>=image.getWidth() || py>=image.getHeight()) continue;
            int color=image.getRGB(px,py); double weight=(i==0?1-fx:fx)*(j==0?1-fy:fy);
            result[0]+=((color>>16)&255)*weight;result[1]+=((color>>8)&255)*weight;result[2]+=(color&255)*weight;
        }
        return result;
    }

    private static double iou(Candidate a,Candidate b) {
        double intersection=Math.max(0,Math.min(a.x+a.w,b.x+b.w)-Math.max(a.x,b.x))
                *Math.max(0,Math.min(a.y+a.h,b.y+b.h)-Math.max(a.y,b.y));
        return intersection/(a.w*a.h+b.w*b.h-intersection);
    }
    private record Candidate(double x,double y,double w,double h,double score,List<Point> points) {}
}
