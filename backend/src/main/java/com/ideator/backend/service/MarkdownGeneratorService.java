package com.ideator.backend.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.ideator.backend.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class MarkdownGeneratorService {
    private final ObjectMapper json;
    private final ProjectWorkflow workflow;
    private static final Pattern RF = Pattern.compile("(?i)\\bRF[- ]?\\d+\\b");
    private static final Pattern EMPTY = Pattern.compile("(?i)\\b(?:TODO|null|placeholder)\\b|\\(?insertar diagrama[^\\n)]*\\)?");
    public record Quality(int percent,String matrix) {}

    JsonNode clean(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return MissingNode.getInstance();
        if (node.isTextual()) {
            String s = EMPTY.matcher(node.asText()).replaceAll("").strip();
            return s.isEmpty() ? MissingNode.getInstance() : TextNode.valueOf(s);
        }
        if (node.isContainerNode()) {
            var out = json.createObjectNode();
            var items = json.createArrayNode();
            if (node.isArray()) node.forEach(v -> {var c = clean(v); if (!c.isMissingNode()) items.add(c);});
            else node.fields().forEachRemaining(e -> {
                var c = clean(e.getValue());
                if (!c.isMissingNode() && !EMPTY.matcher(e.getKey()).find()) out.set(e.getKey(),c);
            });
            return node.isArray() ? items : out;
        }
        return node;
    }

    private Set<String> ids(JsonNode value) {
        var result = new LinkedHashSet<String>();
        RF.matcher(value.toString()).results().forEach(m -> result.add(m.group().toUpperCase(Locale.ROOT).replaceAll("[- ]","")));
        return result;
    }

    private List<String> matches(JsonNode artifacts,String id,String field) {
        var names = new ArrayList<String>();
        for (var artifact : artifacts) {
            artifact = clean(artifact);
            String name = artifact.path(field).asText("").replace("|","\\|").replace("\n"," ");
            if (!name.isBlank() && ids(artifact.path("requirementIds")).contains(id)) names.add(name);
        }
        return names;
    }

    public Quality quality(JsonNode phases) {
        var context = phases.path("CONTEXT").path("content");
        var requirements = ids(clean(context.path("statement")));
        requirements.addAll(ids(clean(context.hasNonNull("requirements") ? context.get("requirements") : context)));
        var matrix = new StringBuilder("| Requisito | Tablas | Endpoints REST | Pantallas |\n|---|---|---|---|\n");
        int links = 0;
        for (String id : requirements) {
            matrix.append("| ").append(id);
            var mappings = List.of(matches(phases.path("DB").path("content").path("tables"),id,"name"),
                    matches(phases.path("API").path("content"),id,"path"),
                    matches(phases.path("UI").path("content").path("screens"),id,"name"));
            for (var names : mappings) {
                if (!names.isEmpty()) links++;
                matrix.append(" | ").append(names.isEmpty() ? "Sin vínculo" : String.join(", ",names));
            }
            matrix.append(" |\n");
        }
        return new Quality(requirements.isEmpty() ? 0 : 100 * links / (3 * requirements.size()),matrix.toString());
    }

    @Transactional
    public String render(UUID id,boolean product) {
        var phases = workflow.snapshot(workflow.open(id,false));
        for (var phase : AgentPhase.values()) {
            if (!"APPROVED".equals(phases.path(phase.name()).path("state").asText()))
                throw new ApiException(HttpStatus.CONFLICT,"Aprueba todas las fases antes de exportar.");
        }
        Quality quality = quality(phases);
        if (quality.percent() < 100) throw new ApiException(HttpStatus.CONFLICT,"Completa la trazabilidad de requisitos (" + quality.percent() + "%).");
        var doc = new StringBuilder(product ? "# Especificación del Producto\n" : "# Arquitectura Definitiva\n");
        if (product) {
            section(doc,"Problema y Contexto",phases,"CONTEXT");
            section(doc,"Modelo Físico de Base de Datos",phases,"DB");
            section(doc,"Endpoints REST",phases,"API");
            section(doc,"Mapa Conceptual de Interfaces",phases,"UI");
            doc.append("\n## Wireframes UI\n");
            for (var html : clean(phases.path("UI").path("content")).findValues("wireframeHtml"))
                block(doc,"html",html.asText());
            doc.append("\n## Matriz de Trazabilidad y Validación de Calidad\n\n").append(quality.matrix())
                    .append("\nCompletitud: ").append(quality.percent()).append("%\n");
        } else {
            section(doc,"Seguridad",phases,"SECURITY");
            section(doc,"Plan de Pruebas",phases,"QA");
            section(doc,"Justificación Técnica y Despliegue",phases,"ARCHITECTURE");
            section(doc,"FinOps",phases,"FINOPS");
            doc.append("\n## Configuración Docker\n");
            try { block(doc,"yaml",new ClassPathResource("ideator-compose.yml").getContentAsString(StandardCharsets.UTF_8)); }
            catch (java.io.IOException e) { throw new IllegalStateException("Falta el manifiesto de despliegue",e); }
        }
        return doc.toString();
    }

    private void section(StringBuilder out,String title,JsonNode phases,String phase) {
        JsonNode data = clean(phases.path(phase).path("content"));
        out.append("\n## ").append(title).append("\n");
        block(out,"json",data.toPrettyString());
        for (String key : List.of("mermaidDiagram","erdSvg","architectureSvg"))
            for (var diagram : data.findValues(key))
                block(out,key.equals("mermaidDiagram") ? "mermaid" : "svg",diagram.asText());
    }

    private void block(StringBuilder out,String language,String code) {
        int longest = Pattern.compile("`+").matcher(code).results().mapToInt(m -> m.group().length()).max().orElse(0);
        String fence = "`".repeat(Math.max(3,longest + 1));
        out.append("\n").append(fence).append(language).append("\n").append(code).append("\n").append(fence).append("\n");
    }
}
