package dev.rota.search;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * The Elasticsearch index {@code rota-rosters} over plain HTTP (JDK HttpClient). No Elasticsearch
 * client library: the REST API is stable, the documents are JSON text built by PostgreSQL, and the
 * project keeps no JSON-library coupling (QUESTIONS P12 W4).
 */
public class SearchIndex {

    public static final String INDEX = "rota-rosters";

    /** Explicit mapping: assignments are nested so employee + time match on the same assignment. */
    static final String MAPPING = """
            {"mappings":{"dynamic":"strict","properties":{
              "rosterId":{"type":"keyword"},
              "fixture":{"type":"keyword"},
              "lastEventType":{"type":"keyword"},
              "score":{"properties":{"hard":{"type":"long"},"medium":{"type":"long"},"soft":{"type":"long"}}},
              "employeeIds":{"type":"keyword"},
              "periodStart":{"type":"date"},
              "periodEnd":{"type":"date"},
              "assignments":{"type":"nested","properties":{
                "seatId":{"type":"keyword"},"employeeId":{"type":"keyword"},"skill":{"type":"keyword"},
                "start":{"type":"date"},"end":{"type":"date"}}}}}}""";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String baseUrl;

    public SearchIndex(String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    /** Creates the index with {@link #MAPPING} when it does not exist. */
    public void ensureIndex() {
        if (send("HEAD", "/" + INDEX, null, null).statusCode() == 200) {
            return;
        }
        HttpResponse<String> created = send("PUT", "/" + INDEX, MAPPING, "application/json");
        // a concurrent creator is fine; anything else is an error
        if (created.statusCode() != 200 && !created.body().contains("resource_already_exists_exception")) {
            throw failure("create index", created);
        }
    }

    /** Deletes the whole index (404 = already gone). */
    public void deleteIndex() {
        HttpResponse<String> response = send("DELETE", "/" + INDEX, null, null);
        if (response.statusCode() != 200 && response.statusCode() != 404) {
            throw failure("delete index", response);
        }
    }

    /** Index or overwrite one document; the id is the roster id, so redelivery never duplicates. */
    public void put(String id, String documentJson) {
        HttpResponse<String> response = send("PUT",
                "/" + INDEX + "/_doc/" + URLEncoder.encode(id, StandardCharsets.UTF_8) + "?refresh=wait_for",
                documentJson, "application/json");
        if (response.statusCode() != 200 && response.statusCode() != 201) {
            throw failure("index document " + id, response);
        }
    }

    /** Bulk request (NDJSON, ends with a newline); fails when any item failed. */
    public void bulk(String ndjson) {
        HttpResponse<String> response = send("POST", "/" + INDEX + "/_bulk?refresh=wait_for", ndjson,
                "application/x-ndjson");
        if (response.statusCode() != 200 || !response.body().replace(" ", "").contains("\"errors\":false")) {
            throw failure("bulk index", response);
        }
    }

    /** Runs a search; returns only the total and the hit sources (filter_path keeps the reply small). */
    public String search(String queryJson) {
        HttpResponse<String> response = send("POST",
                "/" + INDEX + "/_search?filter_path=hits.total.value,hits.hits._source", queryJson, "application/json");
        if (response.statusCode() != 200) {
            throw failure("search", response);
        }
        return response.body();
    }

    private HttpResponse<String> send(String method, String path, String body, String contentType) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(30));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Elasticsearch not reachable at " + baseUrl + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while calling Elasticsearch", e);
        }
    }

    private static IllegalStateException failure(String what, HttpResponse<String> response) {
        String body = response.body() == null ? "" : response.body();
        return new IllegalStateException("Elasticsearch " + what + " failed: HTTP " + response.statusCode() + " "
                + body.substring(0, Math.min(body.length(), 500)));
    }
}
