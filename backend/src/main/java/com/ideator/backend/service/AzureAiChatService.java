// Servicio para interactuar con Azure AI Foundry (ideator-context-agent) y generar respuestas estructuradas en JSON.
package com.ideator.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ideator.backend.dto.AiAnalysisResponse;
import com.ideator.backend.model.ChatMessage;
import com.ideator.backend.model.PhaseSpecification;
import com.ideator.backend.repository.ChatMessageRepository;
import com.ideator.backend.repository.PhaseSpecificationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * AzureAiChatService
 *
 * Consume el agente especializado ideator-context-agent (fase CONTEXT) a través de
 * {@link FoundryAgentOrchestratorService}. El agente en Microsoft Foundry contiene
 * las instrucciones y reglas del sistema para responder con el JSON estructurado:
 * {
 *   "analisisInterno": "...",
 *   "estado": "PREGUNTANDO | BLOQUEO | LISTO_FASE_B",
 *   "respuestaAlUsuario": "...",
 *   "preguntasBloqueantes": ["...", "..."]
 * }
 */
@Service
@Slf4j
public class AzureAiChatService {

    private final FoundryAgentOrchestratorService orchestratorService;
    private final ObjectMapper objectMapper;
    private final ChatMessageRepository chatMessageRepository;
    private final PhaseSpecificationRepository phaseSpecificationRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public AzureAiChatService(FoundryAgentOrchestratorService orchestratorService,
                              ObjectMapper objectMapper,
                              ChatMessageRepository chatMessageRepository,
                              PhaseSpecificationRepository phaseSpecificationRepository) {
        this.orchestratorService = orchestratorService;
        this.objectMapper = objectMapper;
        this.chatMessageRepository = chatMessageRepository;
        this.phaseSpecificationRepository = phaseSpecificationRepository;
    }

    public AzureAiChatService(FoundryAgentOrchestratorService orchestratorService, ObjectMapper objectMapper) {
        this(orchestratorService, objectMapper, null, null);
    }

    /**
     * Envía el mensaje del usuario al agente de contexto de Foundry y devuelve la respuesta estructurada.
     *
     * @param userMessage mensaje del usuario
     * @return {@link AiAnalysisResponse} parseado del JSON devuelto por el agente
     */
    public AiAnalysisResponse chat(String userMessage) {
        try {
            String rawResponse = orchestratorService.callAgent(AgentPhase.CONTEXT, userMessage);
            return parseResponse(rawResponse);
        } catch (Exception e) {
            log.error("Error al invocar ideator-context-agent en Foundry", e);
            AiAnalysisResponse fallback = new AiAnalysisResponse();
            fallback.setAnalisisInterno("Error interno al contactar el modelo.");
            fallback.setEstado("BLOQUEO");
            fallback.setRespuestaAlUsuario("Hubo un problema interno, por favor intenta más tarde.");
            fallback.setPreguntasBloqueantes(Collections.emptyList());
            return fallback;
        }
    }

    public String buildConsolidatedContext(com.ideator.backend.domain.Project project, AgentPhase target) {
        var phases = readTree(project.getWorkflow());
        long id = ProjectWorkflow.legacyId(project.getId());
        var initial = chatMessageRepository.findFirstByProjectIdAndSenderOrderByCreatedAtAsc(id, ChatMessage.Sender.USER);
        var text = new StringBuilder(project.getName()).append("\n").append(project.getDescription() == null ? "" : project.getDescription());
        String statement = phases.path("CONTEXT").path("initialStatement").asText("");
        if (!statement.isBlank()) text.append("\nEnunciado registrado: ").append(statement);
        initial.ifPresent(message -> text.append("\nEnunciado inicial: ").append(message.getContent()));
        var edited = (com.fasterxml.jackson.databind.node.ObjectNode) phases.path("CONTEXT").path("content").deepCopy();
        edited.remove("decisions");
        text.append("\nContexto editado: ").append(edited);
        var recent = new java.util.ArrayList<>(chatMessageRepository.findTop20ByProjectIdOrderByCreatedAtDesc(id));
        Collections.reverse(recent);
        for (var message : recent) {
            if (initial.isPresent() && initial.get().getId().equals(message.getId())) continue;
            text.append("\n").append(message.getSender()).append(": ").append(message.getContent());
            if (message.getAssumptions() != null) text.append("\n").append(message.getAssumptions());
        }
        for (var phase : AgentPhase.values()) {
            if (phase == AgentPhase.CONTEXT || phase.ordinal() >= target.ordinal()) continue;
            var row = phases.path(phase.name());
            if ("APPROVED".equals(row.path("state").asText()))
                text.append("\n").append(phase).append(": ").append(structural(row.path("content")));
        }
        return text.append("\nConserva los códigos RF en requirementIds de cada tabla, endpoint y pantalla.").toString();
    }

    private com.fasterxml.jackson.databind.JsonNode readTree(String value) {
        try { return objectMapper.readTree(value); }
        catch (Exception e) { throw new IllegalStateException("Contexto inválido",e); }
    }

    private com.fasterxml.jackson.databind.JsonNode structural(com.fasterxml.jackson.databind.JsonNode value) {
        if (value.isObject()) {
            var out = objectMapper.createObjectNode();
            value.fields().forEachRemaining(entry -> {
                if (!entry.getKey().matches("(?i).*(svg|html|diagram|mockupUrl).*"))
                    out.set(entry.getKey(),structural(entry.getValue()));
            });
            return out;
        }
        if (value.isArray()) {
            var out = objectMapper.createArrayNode();
            value.forEach(item -> out.add(structural(item)));
            return out;
        }
        if (value.isTextual() && value.asText().length() > 512)
            return objectMapper.getNodeFactory().textNode(value.asText().substring(0,512) + "…");
        return value;
    }

    private AiAnalysisResponse parseResponse(String rawResponse) {
        if (!StringUtils.hasText(rawResponse)) {
            throw new IllegalArgumentException("Respuesta vacía del agente");
        }
        try {
            return objectMapper.readValue(rawResponse, AiAnalysisResponse.class);
        } catch (Exception e) {
            String cleaned = cleanJsonMarkdown(rawResponse);
            try {
                return objectMapper.readValue(cleaned, AiAnalysisResponse.class);
            } catch (Exception ex) {
                log.warn("La respuesta del agente no es JSON estricto, envolviendo en AiAnalysisResponse: {}", rawResponse);
                AiAnalysisResponse resp = new AiAnalysisResponse();
                resp.setAnalisisInterno(rawResponse);
                resp.setEstado("PREGUNTANDO");
                resp.setRespuestaAlUsuario(rawResponse);
                resp.setPreguntasBloqueantes(Collections.emptyList());
                return resp;
            }
        }
    }

    private String cleanJsonMarkdown(String raw) {
        String cleaned = raw.trim();
        if (cleaned.startsWith("```json")) {
            cleaned = cleaned.substring(7);
        } else if (cleaned.startsWith("```")) {
            cleaned = cleaned.substring(3);
        }
        if (cleaned.endsWith("```")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3);
        }
        return cleaned.trim();
    }
}
