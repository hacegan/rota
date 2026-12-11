package dev.rota.ai;

import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.Map;

/**
 * Append-only decision log (JSON lines). The class can only append: no read, rewrite or truncate. Entries
 * carry rule codes, ids and hashes, never prompt or answer text (no PII in the log). If a line cannot be
 * written the request fails: an unaudited decision is not returned (fail closed).
 */
public final class AuditLog {

    private final Path file;
    private final Clock clock;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public AuditLog(Path file, Clock clock) {
        this.file = file.toAbsolutePath().normalize();
        this.clock = clock;
        try {
            Path parent = this.file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create audit log folder for " + this.file, e);
        }
    }

    public synchronized void append(String kind, String subject, String decision, String reason, Map<String, ?> details) {
        Entry entry = new Entry(clock.instant().toString(), kind, subject, decision, reason, details);
        try {
            Files.writeString(file, mapper.writeValueAsString(entry) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("audit log write failed: " + file, e);
        }
    }

    public Path file() {
        return file;
    }

    public record Entry(String at, String kind, String subject, String decision, String reason, Map<String, ?> details) {
    }
}
