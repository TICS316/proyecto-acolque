package com.ideator.backend.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ideator.backend.domain.Project;
import com.ideator.backend.exception.ApiException;
import com.ideator.backend.repository.*;
import com.ideator.backend.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional
public class ProjectWorkflow {
    private final ProjectRepository projects;
    private final ProjectService access;
    private final PhaseSpecificationRepository legacy;
    private final ChatMessageRepository messages;
    private final EndpointSpecRepository endpoints;
    private final ObjectMapper json;

    public static long legacyId(UUID id) { return (long) Math.abs(id.toString().hashCode()); }

    public Project open(UUID id, boolean edit) {
        var principal = (UserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        Project p = projects.lockProject(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,"Proyecto no encontrado."));
        var visible = access.findById(id, principal.getId());
        if (edit && !visible.accessLevel().canEdit())
            throw new ApiException(HttpStatus.FORBIDDEN, "Se requiere permiso de edición.");
        if (p.getWorkflow() == null) initialize(p);
        return p;
    }

    private void initialize(Project p) {
        ObjectNode phases = json.createObjectNode();
        long key = legacyId(p.getId());
        for (AgentPhase phase : AgentPhase.values()) {
            JsonNode content = switch (phase) {
                case CONTEXT -> {
                    var first = messages.findFirstByProjectIdAndSenderOrderByCreatedAtAsc(key, com.ideator.backend.model.ChatMessage.Sender.USER);
                    String idea = first.map(com.ideator.backend.model.ChatMessage::getContent).orElse(p.getDescription());
                    yield json.createObjectNode().put("statement", idea == null ? "" : idea);
                }
                case API -> json.valueToTree(endpoints.findByProjectId(key));
                default -> legacy.findByProjectIdAndPhaseType(key, phase.name())
                        .map(row -> parse(row.getContent())).orElse(json.createObjectNode());
            };
            var row = phases.putObject(phase.name());
            row.set("content", content);
            row.put("state", valid(phase, content) ? "GENERATED" : "PENDING");
        }
        p.setWorkflow(phases.toString());
    }

    public JsonNode parse(String text) {
        try { return json.readTree(text); }
        catch (Exception e) { throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "La especificación requiere JSON válido."); }
    }
    public ObjectNode snapshot(Project p) { return (ObjectNode)parse(p.getWorkflow()); }

    public static boolean valid(AgentPhase phase, JsonNode data) {
        if (data == null || data.isNull()) return false;
        return switch (phase) {
            case CONTEXT -> !data.path("statement").asText("").isBlank();
            case DB -> data.path("tables").isArray() && !data.path("tables").isEmpty();
            case API -> data.isArray() && !data.isEmpty() && java.util.stream.StreamSupport.stream(data.spliterator(),false)
                    .allMatch(e -> !e.path("path").asText("").isBlank() && !e.path("httpMethod").asText("").isBlank());
            case UI -> data.path("screens").isArray() && !data.path("screens").isEmpty();
            default -> data.isObject() && !data.isEmpty();
        };
    }

    public JsonNode save(Project p, AgentPhase phase, JsonNode data) {
        if (!valid(phase,data)) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"Faltan datos de la fase " + phase);
        ObjectNode phases = snapshot(p);
        ObjectNode row = (ObjectNode)phases.get(phase.name());
        if (data.equals(row.get("content")) && !"OUTDATED".equals(row.path("state").asText())) return data;
        if ("APPROVED".equals(row.path("state").asText())) {
            for (var later : AgentPhase.values()) {
                if (later.ordinal() > phase.ordinal()) ((ObjectNode)phases.get(later.name())).put("state","OUTDATED");
            }
        }
        if (phase == AgentPhase.CONTEXT && !row.has("initialStatement")) {
            String original = row.path("content").path("statement").asText("");
            row.put("initialStatement", original.isBlank() ? data.path("statement").asText() : original);
        }
        row.set("content",data);
        row.put("state","GENERATED");
        row.put("editedAt",Instant.now().toString());
        p.setWorkflow(phases.toString());
        return data;
    }

    public void approve(Project p, AgentPhase phase) {
        var phases = snapshot(p);
        for (var previous : AgentPhase.values()) {
            if (previous.ordinal() >= phase.ordinal()) break;
            if (!"APPROVED".equals(phases.path(previous.name()).path("state").asText()))
                throw new ApiException(HttpStatus.CONFLICT,"Aprueba primero la fase " + previous);
        }
        var row = (ObjectNode)phases.get(phase.name());
        if (!valid(phase,row.get("content"))) throw new ApiException(HttpStatus.CONFLICT,"Completa la fase antes de aprobar.");
        if ("APPROVED".equals(row.path("state").asText())) return;
        row.put("state","APPROVED");
        var principal = (UserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        row.withArray("approvals").addObject().put("by",principal.getId().toString()).put("at",Instant.now().toString());
        p.setWorkflow(phases.toString());
    }
}
