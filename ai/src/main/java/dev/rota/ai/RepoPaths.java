package dev.rota.ai;

import java.nio.file.Files;
import java.nio.file.Path;

/** Configured path, or the first {@code relative} file found walking up from the working directory. */
final class RepoPaths {

    private RepoPaths() {
    }

    static Path locate(String configured, String relative) {
        if (configured != null && !configured.isBlank()) {
            Path path = Path.of(configured.strip()).toAbsolutePath().normalize();
            if (!Files.isRegularFile(path)) {
                throw new IllegalStateException(path + " does not exist");
            }
            return path;
        }
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve(relative);
            if (Files.isRegularFile(candidate)) {
                return candidate.normalize();
            }
        }
        throw new IllegalStateException("no " + relative + " found from " + Path.of("").toAbsolutePath());
    }
}
