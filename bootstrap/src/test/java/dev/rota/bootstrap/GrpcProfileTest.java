package dev.rota.bootstrap;

import dev.rota.grpc.v1.ChangeKind;
import dev.rota.grpc.v1.Operation;
import dev.rota.grpc.v1.RepairRequest;
import dev.rota.grpc.v1.Roster;
import dev.rota.grpc.v1.SolveRequest;
import dev.rota.grpc.v1.SolverServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P22 tests 1-2: the internal gRPC SolverService (docs/contracts/proto/rota.proto) over the real use cases,
 * solver and fixtures, through a real loopback channel. Port 0 = a free port; the server reports it.
 * Expected outcomes are the ones RosterApiTest asserts over REST (mini hard 0; sick = one change
 * S06#0 E2 -> E3), so both transports return the same rosters.
 */
@SpringBootTest(properties = "rota.grpc.port=0")
@ActiveProfiles("grpc")
class GrpcProfileTest {

    @Autowired
    private Server grpcServer;

    private ManagedChannel channel;
    private SolverServiceGrpc.SolverServiceBlockingStub solver;

    @BeforeEach
    void setUp() {
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpcServer.getPort()).usePlaintext().build();
        solver = SolverServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
    }

    /** Test 1. */
    @Test
    void solveMiniReturnsFeasibleScore() {
        Roster roster = solver.solve(SolveRequest.newBuilder().setFixture("mini").build());

        assertFalse(roster.getId().isEmpty());
        assertEquals("mini", roster.getFixture());
        assertEquals(Operation.OPERATION_SOLVE, roster.getOperation());
        assertEquals("Europe/Istanbul", roster.getZone());
        assertTrue(roster.getScore().getFeasible());
        assertEquals(0, roster.getScore().getHard());
        assertEquals(0, roster.getScore().getMedium());
        assertTrue(roster.getAssignmentsCount() > 0);
        assertTrue(roster.getAssignments(0).getStart().endsWith("+03:00"));
        assertEquals(0, roster.getUnassignedCount());
        assertEquals(0, roster.getChangesCount());
    }

    /** Test 2. */
    @Test
    void repairSickReturnsChanges() {
        Roster roster = solver.repair(RepairRequest.newBuilder().setFixture("sick").build());

        assertEquals("sick", roster.getFixture());
        assertEquals(Operation.OPERATION_REPAIR, roster.getOperation());
        assertEquals(0, roster.getScore().getHard());
        assertEquals(1, roster.getChangesCount());
        assertEquals("S06#0", roster.getChanges(0).getSeatId());
        assertEquals("E2", roster.getChanges(0).getBefore());
        assertEquals("E3", roster.getChanges(0).getAfter());
        assertEquals(ChangeKind.CHANGE_KIND_REASSIGNED, roster.getChanges(0).getKind());
    }

    @Test
    void unknownFixtureIsInvalidArgument() {
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class,
                () -> solver.solve(SolveRequest.newBuilder().setFixture("../fixtures/mini").build()));
        assertEquals(Status.Code.INVALID_ARGUMENT, e.getStatus().getCode());
        e = assertThrows(StatusRuntimeException.class,
                () -> solver.repair(RepairRequest.newBuilder().setFixture("mini").build()));
        assertEquals(Status.Code.INVALID_ARGUMENT, e.getStatus().getCode());
    }

    @Test
    void serverListensOnLoopbackOnly() {
        assertFalse(grpcServer.getListenSockets().isEmpty());
        for (SocketAddress address : grpcServer.getListenSockets()) {
            InetSocketAddress inet = assertInstanceOf(InetSocketAddress.class, address);
            assertTrue(inet.getAddress().isLoopbackAddress(), "gRPC must bind loopback only, got " + inet);
        }
    }
}
