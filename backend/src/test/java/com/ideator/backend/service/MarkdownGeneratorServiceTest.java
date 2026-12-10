package com.ideator.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.UUID;
import com.ideator.backend.domain.Project;
import com.ideator.backend.exception.ApiException;
import static org.mockito.Mockito.*;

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

    @Test void exportUsesApprovedPersistedPhasesAndPreservesProse() throws Exception {
        var workflow = mock(ProjectWorkflow.class);
        var generator = new MarkdownGeneratorService(mapper, workflow);
        var project = new Project();
        var id = UUID.randomUUID();
        var phases = mapper.createObjectNode();
        for (var phase : AgentPhase.values()) {
            var row = phases.putObject(phase.name());
            row.put("state", "APPROVED");
            row.putObject("content").put("text", "Contenido aprobado " + phase.name() + " para todo el proyecto");
        }
        when(workflow.open(id, false)).thenReturn(project);
        when(workflow.snapshot(project)).thenReturn(phases);
        String product = generator.render(id, true);
        String architecture = generator.render(id, false);
        for (var phase : new AgentPhase[]{AgentPhase.CONTEXT, AgentPhase.DB, AgentPhase.API, AgentPhase.UI})
            assertTrue(product.contains("Contenido aprobado " + phase.name() + " para todo el proyecto"));
        for (var phase : new AgentPhase[]{AgentPhase.SECURITY, AgentPhase.QA, AgentPhase.ARCHITECTURE, AgentPhase.FINOPS})
            assertTrue(architecture.contains("Contenido aprobado " + phase.name() + " para todo el proyecto"));
        assertTrue(product.contains("Completitud: 0%"));
        phases.withObject("/QA").put("state", "OUTDATED");
        assertThrows(ApiException.class, () -> generator.render(id, true));
        assertThrows(ApiException.class, () -> generator.render(id, false));
    }
}
