package dev.rota.knowledge;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Finds a repository folder for the knowledge module: the configured path if set, otherwise the first match of
 * {@code relative} walking up from the working directory (the API runs from the repo root, the tests from
 * bootstrap/). Same approach as the fixtures folder (FixtureFiles), no absolute machine paths.
 */
final class RepoFiles {

    private RepoFiles() {
    }

    static Path locate(String configured, String relative, String marker) {
        if (configured != null && !configured.isBlank()) {
            Path path = Path.of(configured.trim()).toAbsolutePath().normalize();
            if (!Files.isRegularFile(path.resolve(marker))) {
                throw new IllegalStateException(path + " has no " + marker);
            }
            return path;
        }
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve(relative);
            if (Files.isRegularFile(candidate.resolve(marker))) {
                return candidate.normalize();
            }
        }
        throw new IllegalStateException("no " + relative + "/" + marker + " found from " + Path.of("").toAbsolutePath()
                + (relative.startsWith("target/models") ? " - run scripts/fetch-model.ps1 first" : ""));
    }
}
