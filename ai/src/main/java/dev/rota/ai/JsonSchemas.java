package dev.rota.ai;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * The JSON schemas of docs/contracts/ai (packaged as classpath ai/schemas/), validated with the pinned
 * com.networknt:json-schema-validator (VERSIONS.md P25), draft 2020-12. Input is the JSON text, so no
 * Jackson types cross this boundary. UNVERIFIED (QUESTIONS.md P25 Q2): class and method names of the 3.x API.
 */
final class JsonSchemas {

    static final String EXPLANATION_REPORT = "explanation-report";
    static final String CONSTRAINT_PROPOSAL = "constraint-proposal";

    private final Map<String, Schema> schemas;

    JsonSchemas() {
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        schemas = Map.of(
                EXPLANATION_REPORT, registry.getSchema(resource(EXPLANATION_REPORT), InputFormat.JSON),
                CONSTRAINT_PROPOSAL, registry.getSchema(resource(CONSTRAINT_PROPOSAL), InputFormat.JSON));
    }

    /** Validation messages; empty = valid. */
    List<String> errors(String schema, String json) {
        Schema s = schemas.get(schema);
        if (s == null) {
            throw new IllegalArgumentException("unknown schema " + schema);
        }
        var errors = s.validate(json, InputFormat.JSON);
        return errors.stream().map(String::valueOf).toList();
    }

    private static String resource(String name) {
        String path = "ai/schemas/" + name + ".schema.json";
        try (InputStream in = JsonSchemas.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing classpath resource " + path + " (docs/contracts/ai)");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
