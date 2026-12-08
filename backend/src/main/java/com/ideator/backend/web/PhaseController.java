package com.ideator.backend.web;

import com.fasterxml.jackson.databind.*;
import com.ideator.backend.service.*;
import com.ideator.backend.domain.Project;
import com.ideator.backend.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
@RequiredArgsConstructor
@Transactional
public class PhaseController {
    private final ProjectWorkflow workflow;
    private final AzureAiChatService context;
    private final DatabaseSpecService db;
    private final UiMapService ui;
    private final SecuritySpecService security;
    private final QaSpecService qa;
    private final ArchitectureSpecService arch;
    private final FinopsSpecService finops;
    private final FoundryAgentOrchestratorService agents;
    private final ChatController chat;
    private final MarkdownGeneratorService markdown;

    private AgentPhase phase(String path) {
        return switch (path.toLowerCase(Locale.ROOT)) {
            case "context","a" -> AgentPhase.CONTEXT;
            case "db-spec","db","b" -> AgentPhase.DB;
            case "api-spec","api","c" -> AgentPhase.API;
            case "ui-map","ui","d" -> AgentPhase.UI;
            case "security-spec","security","sec","e" -> AgentPhase.SECURITY;
            case "qa-spec","qa","f" -> AgentPhase.QA;
            case "architecture","arch","g" -> AgentPhase.ARCHITECTURE;
            case "finops-spec","finops","h" -> AgentPhase.FINOPS;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST,"Fase desconocida");
        };
    }

    @GetMapping("/phases")
    public Map<String,Object> status(@PathVariable UUID projectId) {
        var phases = workflow.snapshot(workflow.open(projectId,false));
        var states = new LinkedHashMap<String,String>();
        for (var phase : AgentPhase.values()) states.put(phase.name(),phases.path(phase.name()).path("state").asText());
        return Map.of("states",states,"completeness",markdown.quality(phases).percent());
    }

    @GetMapping("/{path:context|db-spec|api-spec|ui-map|security-spec|qa-spec|architecture|finops-spec}")
    public JsonNode read(@PathVariable UUID projectId,@PathVariable String path) {
        return workflow.snapshot(workflow.open(projectId,false)).path(phase(path).name()).get("content");
    }

    @PutMapping("/{path:context|db-spec|api-spec|ui-map|security-spec|qa-spec|architecture|finops-spec}")
    public JsonNode save(@PathVariable UUID projectId,@PathVariable String path,@RequestBody JsonNode content) {
        return workflow.save(workflow.open(projectId,true),phase(path),content);
    }

    @PutMapping("/phases/{path}/approve")
    public void approve(@PathVariable UUID projectId,@PathVariable String path) {
        workflow.approve(workflow.open(projectId,true),phase(path));
    }

    @PostMapping("/phases/{path}")
    public Object execute(@PathVariable UUID projectId,@PathVariable String path,@RequestBody(required=false) JsonNode body) {
        if (phase(path) == AgentPhase.CONTEXT) {
            var request = new com.ideator.backend.dto.ChatRequestDto();
            request.setContent(body == null ? "" : body.path("content").asText());
            return chat.chat(projectId,request);
        }
        return Map.of("phase",path.toUpperCase(Locale.ROOT),"result",generate(projectId,path,body));
    }

    @PostMapping("/{path:db-spec|api-spec|ui-map|security-spec|qa-spec|architecture|finops-spec}")
    public JsonNode generate(@PathVariable UUID projectId,@PathVariable String path,@RequestBody(required=false) JsonNode body) {
        Project p = workflow.open(projectId,true);
        AgentPhase phase = phase(path);
        if (phase == AgentPhase.API && body != null && body.isArray() && !body.isEmpty())
            return workflow.save(p,phase,body);
        var phases = workflow.snapshot(p);
        for (var earlier : AgentPhase.values()) {
            if (earlier.ordinal() >= phase.ordinal()) break;
            if (!"APPROVED".equals(phases.path(earlier.name()).path("state").asText()))
                throw new ApiException(HttpStatus.CONFLICT,"Aprueba primero la fase " + earlier);
        }
        long key = ProjectWorkflow.legacyId(projectId);
        String prompt = context.buildConsolidatedContext(p,phase) + "\n" +
                (body == null ? "" : body.path("prompt").asText(body.path("content").asText("")));
        String output = switch (phase) {
            case DB -> db.generatePhysicalModel(prompt);
            case API -> agents.callAgent(phase,prompt + "\nDevuelve un array JSON de endpoints con httpMethod, path, requestBody, responseBody, statusCodes y requirementIds.");
            case UI -> ui.generateUiMap(key,prompt);
            case SECURITY -> security.generateSecuritySpec(key,prompt);
            case QA -> qa.generateQaSpec(key,prompt);
            case ARCHITECTURE -> arch.generateArchitectureSpec(key,prompt);
            case FINOPS -> finops.generateFinopsSpec(key,prompt);
            default -> throw new IllegalArgumentException();
        };
        JsonNode data = workflow.parse(output);
        if (phase == AgentPhase.API && data.isObject()) data = data.path("endpoints");
        return workflow.save(p,phase,data);
    }
}
