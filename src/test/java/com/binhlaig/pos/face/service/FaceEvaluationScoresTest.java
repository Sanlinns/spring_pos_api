package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** Opt-in authorized offline evaluation. Never enrolls, grants approval or reads production keys. */
class FaceEvaluationScoresTest {
    @Test
    @EnabledIfEnvironmentVariable(named="FACE_EVALUATION_MANIFEST",matches=".+")
    void exportAuthorizedPairScoresUsingProductionJavaAdapters() throws Exception {
        var manifest=new ObjectMapper().readTree(Path.of(System.getenv("FACE_EVALUATION_MANIFEST")).toFile());
        assertThat(manifest.path("authorizationRecord").asText()).isNotBlank();
        var pairs=manifest.path("pairs");assertThat(pairs.isArray() && !pairs.isEmpty()).isTrue();
        Path output=Path.of(Objects.requireNonNull(System.getenv("FACE_EVALUATION_OUTPUT"))).toAbsolutePath().normalize();
        // Evaluation data belongs in a protected directory outside the repository.
        assertThat(output.getParent().toRealPath().startsWith(Path.of(".").toRealPath())).isFalse();
        var properties=new FaceProperties();properties.setAuthEnabled(true);
        properties.setModelDirectory(System.getenv().getOrDefault("FACE_MODEL_DIRECTORY","./models/face"));
        List<String> rows=new ArrayList<>();rows.add("label,score,model_version,camera,lighting,quality,tablet");
        try(var models=new FaceModelService(properties)) {
            models.initialize();var adapter=new OpenCvFaceModels(models);
            for(var pair:pairs) {
                String leftSubject=required(pair,"leftSubject"),rightSubject=required(pair,"rightSubject");
                float[] left=null,right=null;
                try {
                    left=embedding(adapter,required(pair,"left"));right=embedding(adapter,required(pair,"right"));
                    String label=leftSubject.equals(rightSubject)?"genuine":"impostor";
                    rows.add(label+","+FaceWorkflow.cosine(left,right)+","+OpenCvFaceModels.VERSION+","
                            +csv(required(pair,"camera"))+","+csv(required(pair,"lighting"))+","
                            +csv(required(pair,"quality"))+","+csv(required(pair,"tablet")));
                } finally {if(left!=null)Arrays.fill(left,0);if(right!=null)Arrays.fill(right,0);}
            }
        }
        Files.write(output,rows,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
    }

    private static float[] embedding(OpenCvFaceModels adapter,String path) throws Exception {
        var image=ImageIO.read(Path.of(path).toFile());assertThat(image).isNotNull();
        try(var value=adapter.generate(image,adapter.detectExactlyOne(image))) {return value.values();}
        finally {image.flush();}
    }
    private static String required(JsonNode node,String field) {
        String value=node.path(field).asText();assertThat(value).isNotBlank();return value;
    }
    private static String csv(String value) {return "\""+value.replace("\"","\"\"")+"\"";}
}
