package dev.rota.bootstrap;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * P18 hardening, every profile (default included; behaviour for valid requests is unchanged).
 * <ul>
 *   <li>Security response headers on every response (ASVS V14.4).</li>
 *   <li>/api/**: a declared body larger than {@link #MAX_BODY_BYTES} is refused with 413 (the API
 *       reads no request bodies; Tomcat limits headers and swallowed bodies, application.properties).</li>
 *   <li>/api/**: input validation of every query parameter and path segment, before any controller:
 *       one value per parameter, at most 256 characters, no control characters; stricter patterns for
 *       known parameters. {@code fixture} is validated by its allow-list in the use cases
 *       (unknown_fixture), {@code from}/{@code to} by the search controller's ISO-8601 parser.</li>
 * </ul>
 * Rejections are JSON {@link ErrorResponse} bodies; parameter values are never echoed.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiHardeningFilter extends OncePerRequestFilter {

    static final long MAX_BODY_BYTES = 64 * 1024;
    static final int MAX_PARAM_LENGTH = 256;

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,31}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final Pattern PATH_SEGMENT = Pattern.compile("[A-Za-z0-9._~-]{1,64}");
    private static final Map<String, Pattern> PARAMS = Map.of(
            "employeeId", Pattern.compile("[A-Za-z0-9_.-]{1,64}"),
            "q", Pattern.compile("[^\\p{Cntrl}]{0,200}"));

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");

        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-store");
            if (request.getContentLengthLong() > MAX_BODY_BYTES) {
                reject(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, ErrorResponse.PAYLOAD_TOO_LARGE,
                        "request body larger than " + MAX_BODY_BYTES + " bytes");
                return;
            }
            String problem = invalidPath(path);
            if (problem == null) {
                problem = invalidParameter(request);
            }
            if (problem != null) {
                reject(response, HttpServletResponse.SC_BAD_REQUEST, ErrorResponse.INVALID_PARAMETER, problem);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static String invalidPath(String path) {
        for (String segment : path.substring(1).split("/", -1)) {
            if (!PATH_SEGMENT.matcher(segment).matches()) {
                return "invalid path segment";
            }
        }
        return null;
    }

    private static String invalidParameter(HttpServletRequest request) {
        for (Map.Entry<String, String[]> parameter : request.getParameterMap().entrySet()) {
            String name = parameter.getKey();
            String label = NAME.matcher(name).matches() ? "query parameter '" + name + "'" : "query parameter";
            String[] values = parameter.getValue();
            if (!NAME.matcher(name).matches() || values.length != 1) {
                return label + " is invalid (one value per parameter)";
            }
            String value = values[0];
            Pattern pattern = PARAMS.get(name);
            boolean valid = value.length() <= MAX_PARAM_LENGTH && !CONTROL.matcher(value).find()
                    && (pattern == null || pattern.matcher(value).matches());
            if (!valid) {
                return label + " is invalid";
            }
        }
        return null;
    }

    private static void reject(HttpServletResponse response, int status, String error, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        // message is built from constants and validated names only; quotes cannot occur in it
        response.getWriter().write("{\"error\":\"" + error + "\",\"message\":\"" + message + "\"}");
    }
}
