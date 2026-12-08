package dev.rota.grpc;

import dev.rota.application.RepairSickCall;
import dev.rota.application.Roster;
import dev.rota.application.SolveRoster;
import dev.rota.application.UnknownFixtureException;
import dev.rota.grpc.v1.RepairRequest;
import dev.rota.grpc.v1.SolveRequest;
import dev.rota.grpc.v1.SolverServiceGrpc;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * {@code rota.v1.SolverService} (docs/contracts/proto/rota.proto). Thin, like RosterController: request
 * in, use case, message out. Unknown fixture -> INVALID_ARGUMENT with the use case's message (it lists the
 * allowed fixtures); any other failure -> INTERNAL with a fixed description, details only in the log.
 */
public final class SolverGrpcService extends SolverServiceGrpc.SolverServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(SolverGrpcService.class);

    private final SolveRoster solveRoster;
    private final RepairSickCall repairSickCall;

    public SolverGrpcService(SolveRoster solveRoster, RepairSickCall repairSickCall) {
        this.solveRoster = Objects.requireNonNull(solveRoster, "solveRoster");
        this.repairSickCall = Objects.requireNonNull(repairSickCall, "repairSickCall");
    }

    @Override
    public void solve(SolveRequest request, StreamObserver<dev.rota.grpc.v1.Roster> response) {
        respond(response, () -> solveRoster.solve(request.getFixture()));
    }

    @Override
    public void repair(RepairRequest request, StreamObserver<dev.rota.grpc.v1.Roster> response) {
        respond(response, () -> repairSickCall.repair(request.getFixture()));
    }

    private static void respond(StreamObserver<dev.rota.grpc.v1.Roster> response, Supplier<Roster> useCase) {
        Roster roster;
        try {
            roster = useCase.get();
        } catch (UnknownFixtureException e) {
            response.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
            return;
        } catch (RuntimeException e) {
            LOG.error("gRPC SolverService call failed", e);
            response.onError(Status.INTERNAL.withDescription("internal error").asRuntimeException());
            return;
        }
        response.onNext(GrpcRosterMapper.toMessage(roster));
        response.onCompleted();
    }
}
