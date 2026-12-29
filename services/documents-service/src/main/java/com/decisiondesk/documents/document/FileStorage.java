package com.decisiondesk.documents.document;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.decisiondesk.documents.config.DocumentsProperties;

/**
 * Original PDFs on a volume shared with Ingestion & RAG Service, as {storageDir}/{orgId}/{documentId}.pdf.
 * This service writes/deletes; Ingestion only ever reads. Never served over HTTP.
 */
@Component
public class FileStorage {

    private final Path root;

    public FileStorage(DocumentsProperties properties) {
        this.root = Path.of(properties.storageDir()).toAbsolutePath().normalize();
    }

    public String pathFor(UUID organizationId, UUID documentId) {
        return organizationId + "/" + documentId + ".pdf";
    }

    public void write(String relativePath, byte[] content) {
        Path target = resolve(relativePath);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content, StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new UncheckedIOException("Could not store " + relativePath, ex);
        }
    }

    public void deleteQuietly(String relativePath) {
        try {
            Files.deleteIfExists(resolve(relativePath));
        } catch (IOException ignored) {
            // an orphan file is harmless; the database row is the source of truth
        }
    }

    private Path resolve(String relativePath) {
        Path path = root.resolve(relativePath).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("Path escapes the storage directory");
        }
        return path;
    }
}
