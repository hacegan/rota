package dev.rota.application;

import java.util.Objects;

/** A policy document of the knowledge base (P24): stable id (file name), title and plain text. */
public record PolicyDocument(String id, String title, String text) {

    public PolicyDocument {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(text, "text");
    }
}
