package com.ideator.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;

class MarkdownGeneratorServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final MarkdownGeneratorService service = new MarkdownGeneratorService(mapper,null);

    @Test void removesNestedMarkers() throws Exception {
        var data = mapper.readTree("{\"a\":[null,\"TODO\",\" \",\"(Insertar diagrama aquí)\",\"RF01\"],\"z\":\"null\"}");
        assertEquals("{\"a\":[\"RF01\"]}",service.clean(data).toString());
    }

    @Test void missingLinksCannotPassQualityGate() throws Exception {
        var data = mapper.readTree("{\"CONTEXT\":{\"content\":{\"statement\":\"RF01 RF02\"}},\"DB\":{\"content\":{\"tables\":[{\"name\":\"familia\",\"requirementIds\":[\"RF01\"]}]}}}");
        assertEquals(16,service.quality(data).percent());
    }

    @Test void documentationMatchesDeployment() throws Exception {
        assertEquals(Files.readString(Path.of("../docker-compose.yml")).strip().replace("\r",""),
                Files.readString(Path.of("src/main/resources/ideator-compose.yml")).strip().replace("\r",""));
    }
}
