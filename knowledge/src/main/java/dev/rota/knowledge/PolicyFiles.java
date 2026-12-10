package dev.rota.knowledge;

import dev.rota.application.PolicyDocument;
import dev.rota.application.PolicySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * {@link PolicySource} over the markdown files of fixtures/policies (P24). Document id = file name without
 * ".md"; title = the first "# " heading (else the id); text = the rest. Sorted by file name (stable order).
 */
public final class PolicyFiles implements PolicySource {

    private final Path dir;

    public PolicyFiles(Path dir) {
        this.dir = dir;
    }

    public static Path locate(String configured) {
        return RepoFiles.locate(configured, "fixtures/policies", "eval.json");
    }

    @Override
    public List<PolicyDocument> documents() {
        try (Stream<Path> files = Files.list(dir)) {
            List<PolicyDocument> documents = new ArrayList<>();
            for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".md")).sorted().toList()) {
                documents.add(parse(file));
            }
            return documents;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read policies in " + dir, e);
        }
    }

    static PolicyDocument parse(String id, String content) {
        String title = id;
        StringBuilder text = new StringBuilder();
        for (String line : content.replace("\r\n", "\n").split("\n", -1)) {
            if (title.equals(id) && line.startsWith("# ")) {
                title = line.substring(2).strip();
            } else {
                text.append(line).append('\n');
            }
        }
        return new PolicyDocument(id, title, text.toString().strip());
    }

    private static PolicyDocument parse(Path file) throws IOException {
        String name = file.getFileName().toString();
        return parse(name.substring(0, name.length() - ".md".length()), Files.readString(file, StandardCharsets.UTF_8));
    }
}
