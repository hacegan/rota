package dev.rota.grpc;

import dev.rota.application.RepairSickCall;
import dev.rota.application.SolveRoster;
import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/**
 * Internal gRPC server (P22, ADR 0009), only under Spring profile {@code grpc}. Wired by hand like
 * P10-P15 (no gRPC Spring Boot starter). Binds the loopback address only, so callers on other hosts
 * cannot reach it; plaintext, because it never leaves the machine (in Kubernetes the ambient mesh
 * carries pod traffic over mTLS, ADR 0008).
 *
 * <p>Property: {@code rota.grpc.port} [9090] (application-grpc.properties); 0 picks a free port (tests).
 */
@Configuration(proxyBeanMethods = false)
@Profile("grpc")
public class GrpcConfiguration {

    @Bean
    SolverGrpcService solverGrpcService(SolveRoster solveRoster, RepairSickCall repairSickCall) {
        return new SolverGrpcService(solveRoster, repairSickCall);
    }

    /** Started when the context starts; stopped with the context. */
    @Bean(destroyMethod = "shutdownNow")
    Server grpcServer(SolverGrpcService solverGrpcService, @Value("${rota.grpc.port:9090}") int port) throws IOException {
        return NettyServerBuilder.forAddress(new InetSocketAddress(InetAddress.getLoopbackAddress(), port))
                .addService(solverGrpcService)
                .build()
                .start();
    }
}
