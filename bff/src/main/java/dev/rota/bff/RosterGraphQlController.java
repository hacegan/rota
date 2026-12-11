package dev.rota.bff;

import dev.rota.application.GetRoster;
import dev.rota.application.RepairSickCall;
import dev.rota.application.RosterNotFoundException;
import dev.rota.application.SolveRoster;
import dev.rota.application.UnknownFixtureException;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.Objects;

/**
 * Resolvers of docs/contracts/graphql/rota.graphqls. Thin, like RosterController: arguments in, use case,
 * view out. Registered as a bean by {@link BffConfiguration} (profile bff only), not by component scan.
 *
 * <p>Errors: unknown fixture -> GraphQL error BAD_REQUEST with the use case's message (it lists the allowed
 * fixtures); unknown roster id -> {@code roster: null}; anything else -> Spring GraphQL's INTERNAL_ERROR,
 * which carries no exception text.
 */
@Controller
public class RosterGraphQlController {

    private final SolveRoster solveRoster;
    private final RepairSickCall repairSickCall;
    private final GetRoster getRoster;
    private final RosterFanOut fanOut;

    public RosterGraphQlController(SolveRoster solveRoster, RepairSickCall repairSickCall, GetRoster getRoster,
                                   RosterFanOut fanOut) {
        this.solveRoster = Objects.requireNonNull(solveRoster, "solveRoster");
        this.repairSickCall = Objects.requireNonNull(repairSickCall, "repairSickCall");
        this.getRoster = Objects.requireNonNull(getRoster, "getRoster");
        this.fanOut = Objects.requireNonNull(fanOut, "fanOut");
    }

    /** P27: several rosters at once, read in parallel on virtual threads ({@link RosterFanOut}). */
    @QueryMapping
    public List<GraphQlRoster> rosters(@Argument List<String> ids) {
        return fanOut.fetch(ids).stream().map(r -> r == null ? null : GraphQlRoster.from(r))
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
    }

    @QueryMapping
    public GraphQlRoster roster(@Argument String id) {
        try {
            return GraphQlRoster.from(getRoster.get(id));
        } catch (RosterNotFoundException e) {
            return null;
        }
    }

    @MutationMapping
    public GraphQlRoster solve(@Argument String fixture) {
        return GraphQlRoster.from(solveRoster.solve(fixture));
    }

    @MutationMapping
    public GraphQlRoster repair(@Argument String fixture) {
        return GraphQlRoster.from(repairSickCall.repair(fixture));
    }

    @GraphQlExceptionHandler
    public GraphQLError fanOutLimit(RosterFanOut.FanOutLimitException e, DataFetchingEnvironment environment) {
        return GraphqlErrorBuilder.newError(environment)
                .errorType(ErrorType.BAD_REQUEST)
                .message(e.getMessage())
                .build();
    }

    @GraphQlExceptionHandler
    public GraphQLError unknownFixture(UnknownFixtureException e, DataFetchingEnvironment environment) {
        return GraphqlErrorBuilder.newError(environment)
                .errorType(ErrorType.BAD_REQUEST)
                .message(e.getMessage())
                .build();
    }
}
