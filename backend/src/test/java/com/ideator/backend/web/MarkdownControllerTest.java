package com.ideator.backend.web;

import com.ideator.backend.service.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarkdownControllerTest {
    @Test void downloadsWithOrWithoutBackup() {
        var markdown = mock(MarkdownGeneratorService.class);
        var storage = mock(BlobArtifactStorageService.class);
        var controller = new MarkdownController(markdown,storage);
        var id = UUID.randomUUID();
        for (String kind : List.of("product","architecture")) {
            boolean product = kind.equals("product");
            String file = product ? "Especificacion_Producto.md" : "Arquitectura_Definitiva.md";
            String path = "projects/"+id+"/"+file;
            when(markdown.render(id,product)).thenReturn("á");
            when(storage.backup(id,file,"á")).thenReturn(product ? Optional.of(path) : Optional.empty());
            var response = controller.download(id,kind);
            assertEquals("á",response.getBody());
            assertEquals(product ? path : null,response.getHeaders().getFirst("X-Azure-Blob-Path"));
            assertTrue(response.getHeaders().getContentDisposition().toString().contains(file));
        }
    }
}
