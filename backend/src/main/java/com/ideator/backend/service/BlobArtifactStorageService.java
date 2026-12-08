package com.ideator.backend.service;

import com.azure.core.util.BinaryData;
import com.azure.storage.blob.BlobServiceClientBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import lombok.extern.slf4j.Slf4j;
import java.util.*;

@Service
@Slf4j
public class BlobArtifactStorageService {
    private final String connection;
    public BlobArtifactStorageService(@Value("${azure.storage.connection-string:}") String connection) {
        this.connection = connection;
    }

    public Optional<String> backup(UUID projectId,String name,String markdown) {
        if (connection.isBlank()) return Optional.empty();
        String path = "projects/" + projectId + "/" + name;
        try {
            var container = new BlobServiceClientBuilder().connectionString(connection).buildClient()
                    .getBlobContainerClient("ideator-artifacts");
            container.createIfNotExists();
            container.getBlobClient(path).upload(BinaryData.fromString(markdown),true);
            return Optional.of(path);
        } catch (RuntimeException e) {
            log.warn("Respaldo Blob no disponible para proyecto {} ({})",projectId,e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
