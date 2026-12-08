package com.ideator.backend.web;
import com.ideator.backend.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/markdown")
@RequiredArgsConstructor
public class MarkdownController {
    private final MarkdownGeneratorService markdown;
    private final BlobArtifactStorageService storage;

    @GetMapping("/{type:product|architecture}")
    public ResponseEntity<String> download(@PathVariable UUID projectId,@PathVariable String type) {
        boolean product = type.equals("product");
        String name = product ? "Especificacion_Producto.md" : "Arquitectura_Definitiva.md";
        String content = markdown.render(projectId,product);
        var response = ResponseEntity.ok().contentType(MediaType.parseMediaType("text/markdown;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"" + name + "\"");
        storage.backup(projectId,name,content).ifPresent(path -> response.header("X-Azure-Blob-Path",path));
        return response.body(content);
    }
}
