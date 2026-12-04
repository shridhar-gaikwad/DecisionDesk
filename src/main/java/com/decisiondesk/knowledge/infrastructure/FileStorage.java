package com.decisiondesk.knowledge.infrastructure;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.decisiondesk.config.DecisionDeskProperties;

/** Original PDFs on disk as {storageDir}/{orgId}/{documentId}.pdf. Never served publicly. */
@Component
public class FileStorage {

    private final Path root;

    public FileStorage(DecisionDeskProperties properties) {
        this.root = Path.of(properties.knowledge().storageDir()).toAbsolutePath().normalize();
    }

    /** Relative path stored in the database. */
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

    public byte[] read(String relativePath) {
        try {
            return Files.readAllBytes(resolve(relativePath));
        } catch (IOException ex) {
            throw new UncheckedIOException("Could not read " + relativePath, ex);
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
