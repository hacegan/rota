package dev.rota.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Edge gateway in front of the Rota API (P27). A separate process with its own main: it only speaks HTTP
 * to the API and Redis, and imports no Rota module (ArchUnit: GatewayArchitectureTest). Routes and edge
 * filters exist only under Spring profile {@code gateway} (scripts/run-gateway.ps1). Bound to 127.0.0.1.
 */
@SpringBootApplication
public class RotaGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(RotaGatewayApplication.class, args);
    }
}
