package com.ideator.backend.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ideator.backend.dto.*;
import com.ideator.backend.model.ChatMessage;
import com.ideator.backend.repository.ChatMessageRepository;
import com.ideator.backend.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RequiredArgsConstructor
@RestController
@Transactional
@RequestMapping("/api/v1/projects/{projectId}/chat")
public class ChatController {
    private final ProjectWorkflow workflow;
    private final AzureAiChatService agent;
    private final ChatMessageRepository messages;
    private final ObjectMapper mapper;

    @GetMapping
    public List<ChatMessage> history(@PathVariable UUID projectId) {
        workflow.open(projectId,false);
        return messages.findByProjectIdOrderByCreatedAtAsc(ProjectWorkflow.legacyId(projectId));
    }

    @PostMapping
    public AiAnalysisResponse chat(@PathVariable UUID projectId,@RequestBody ChatRequestDto request) {
        var p = workflow.open(projectId,true);
        long key = ProjectWorkflow.legacyId(projectId);
        String input = request.getContent();
        if (input == null || input.isBlank()) throw new com.ideator.backend.exception.ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,"Escribe el mensaje de contexto.");
        String prompt = agent.buildConsolidatedContext(p,AgentPhase.CONTEXT) + "\nMensaje actual: " + input;
        var response = normalizeResponse(agent.chat(prompt));
        messages.save(new ChatMessage(key,ChatMessage.Sender.USER,input,"ENVIADO"));
        var reply = new ChatMessage(key,ChatMessage.Sender.AI,response.getRespuestaAlUsuario(),response.getEstado());
        reply.setAssumptions(mapper.valueToTree(response).toString());
        messages.save(reply);
        var data = (ObjectNode)workflow.snapshot(p).path("CONTEXT").path("content").deepCopy();
        if (data.path("statement").asText("").isBlank()) data.put("statement",input);
        data.withArray("decisions").addObject().put("input",input).put("response",response.getRespuestaAlUsuario());
        data.set("blockingQuestions",mapper.valueToTree(response.getPreguntasBloqueantes()));
        workflow.save(p,AgentPhase.CONTEXT,data);
        if ("BLOQUEO".equals(response.getEstado())) p.setStatus(com.ideator.backend.domain.enums.ProjectStatus.PAUSED_PENDING_INFO);
        return response;
    }

    private AiAnalysisResponse normalizeResponse(AiAnalysisResponse response) {
        var safe = response == null ? new AiAnalysisResponse() : response;
        if (!StringUtils.hasText(safe.getAnalisisInterno())) {
            safe.setAnalisisInterno("El agente no devolvió un análisis interno.");
        }
        if (!StringUtils.hasText(safe.getEstado())) {
            safe.setEstado("BLOQUEO");
        }
        if (!StringUtils.hasText(safe.getRespuestaAlUsuario())) {
            safe.setRespuestaAlUsuario("La respuesta de IA quedó pendiente de completar. Revisa los supuestos y vuelve a intentarlo.");
        }
        if (safe.getPreguntasBloqueantes() == null) {
            safe.setPreguntasBloqueantes(Collections.emptyList());
        }
        return safe;
    }
}
