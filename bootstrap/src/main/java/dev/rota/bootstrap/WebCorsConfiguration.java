package dev.rota.bootstrap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Lets the web demo (Next.js, http://localhost:3000 by default) call the API from the browser.
 * Only {@code /api/**}, only GET/POST, only the configured web origin ({@code rota.web.origin};
 * a comma-separated list is also accepted). The {@code Location} header is exposed so the page
 * can read the stored roster's URL. P08 renamed the property from {@code rota.cors.allowed-origins}.
 * P23: under profile {@code bff} the same origins may also POST to {@code /graphql} (web GraphQL mode).
 */
@Configuration(proxyBeanMethods = false)
public class WebCorsConfiguration implements WebMvcConfigurer {

    private final String[] allowedOrigins;
    private final boolean bff;

    public WebCorsConfiguration(@Value("${rota.web.origin:http://localhost:3000}") String[] allowedOrigins,
                                Environment environment) {
        this.allowedOrigins = allowedOrigins.clone();
        this.bff = environment.acceptsProfiles(Profiles.of("bff"));
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST")
                .exposedHeaders("Location");
        if (bff) {
            registry.addMapping("/graphql")
                    .allowedOrigins(allowedOrigins)
                    .allowedMethods("POST");
        }
    }
}
