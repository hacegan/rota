package dev.rota.bootstrap;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P22 tests 3-4: the GraphQL BFF (docs/contracts/graphql/rota.graphqls) over real HTTP on a random port,
 * the real use cases, solver and fixtures, and the default in-memory roster store. The documents carry no
 * quotes (arguments go in "variables"), so the JSON bodies need no escaping. Expected outcomes are the ones
 * RosterApiTest asserts over REST. Accept is application/json, so execution errors stay HTTP 200 with an
 * "errors" array (GraphQL over HTTP).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("bff")
class BffProfileTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static final String SOLVE = "mutation Solve($fixture: String!) { solve(fixture: $fixture) "
            + "{ id fixture operation zone score { hard medium soft feasible } assignments { seatId start employeeId } "
            + "unassigned { seatId } changes { seatId } } }";

    @Value("${local.server.port}")
    private int port;

    /** Test 3. */
    @Test
    void solveMutationReturnsScore() throws Exception {
        String body = graphql(SOLVE, "{\"fixture\":\"mini\"}");

        assertFalse(body.contains("\"errors\""), body);
        assertEquals("mini", JsonPath.read(body, "$.data.solve.fixture"));
        assertEquals("SOLVE", JsonPath.read(body, "$.data.solve.operation"));
        assertEquals("Europe/Istanbul", JsonPath.read(body, "$.data.solve.zone"));
        assertEquals(0, ((Number) JsonPath.read(body, "$.data.solve.score.hard")).intValue());
        assertEquals(0, ((Number) JsonPath.read(body, "$.data.solve.score.medium")).intValue());
        assertEquals(Boolean.TRUE, JsonPath.read(body, "$.data.solve.score.feasible"));
        List<?> assignments = JsonPath.read(body, "$.data.solve.assignments");
        assertFalse(assignments.isEmpty());
        assertTrue(JsonPath.<String>read(body, "$.data.solve.assignments[0].start").endsWith("+03:00"));
        assertEquals(0, JsonPath.<List<?>>read(body, "$.data.solve.unassigned").size());
    }

    /** Test 4: a roster stored by the solve mutation is read back by id from the in-memory store. */
    @Test
    void rosterQueryReturnsStoredRoster() throws Exception {
        String solved = graphql(SOLVE, "{\"fixture\":\"mini\"}");
        String id = JsonPath.read(solved, "$.data.solve.id");

        String body = graphql("query Roster($id: ID!) { roster(id: $id) { id fixture operation score { hard feasible } "
                + "assignments { seatId employeeId } } }", "{\"id\":\"" + id + "\"}");

        assertFalse(body.contains("\"errors\""), body);
        assertEquals(id, JsonPath.read(body, "$.data.roster.id"));
        assertEquals("mini", JsonPath.read(body, "$.data.roster.fixture"));
        assertEquals("SOLVE", JsonPath.read(body, "$.data.roster.operation"));
        assertEquals(Boolean.TRUE, JsonPath.read(body, "$.data.roster.score.feasible"));
        assertEquals(JsonPath.<List<?>>read(solved, "$.data.solve.assignments").size(),
                JsonPath.<List<?>>read(body, "$.data.roster.assignments").size());
    }

    @Test
    void unknownRosterIsNull() throws Exception {
        String body = graphql("query Roster($id: ID!) { roster(id: $id) { id } }", "{\"id\":\"does-not-exist\"}");

        assertFalse(body.contains("\"errors\""), body);
        assertNull(JsonPath.read(body, "$.data.roster"));
    }

    @Test
    void repairMutationReturnsChanges() throws Exception {
        String body = graphql("mutation Repair($fixture: String!) { repair(fixture: $fixture) "
                + "{ operation changes { seatId before after kind } } }", "{\"fixture\":\"sick\"}");

        assertFalse(body.contains("\"errors\""), body);
        assertEquals("REPAIR", JsonPath.read(body, "$.data.repair.operation"));
        assertEquals("S06#0", JsonPath.read(body, "$.data.repair.changes[0].seatId"));
        assertEquals("E2", JsonPath.read(body, "$.data.repair.changes[0].before"));
        assertEquals("E3", JsonPath.read(body, "$.data.repair.changes[0].after"));
        assertEquals("REASSIGNED", JsonPath.read(body, "$.data.repair.changes[0].kind"));
    }

    @Test
    void unknownFixtureIsBadRequestError() throws Exception {
        String body = graphql(SOLVE, "{\"fixture\":\"sick\"}");

        assertEquals("BAD_REQUEST", JsonPath.read(body, "$.errors[0].extensions.classification"));
        assertTrue(JsonPath.<String>read(body, "$.errors[0].message").contains("unknown fixture"));
    }

    @Test
    void graphiqlIsServedInBffProfile() throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/graphiql"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertNotEquals(404, response.statusCode());
    }

    private String graphql(String document, String variablesJson) throws Exception {
        String json = "{\"query\":\"" + document + "\",\"variables\":" + variablesJson + "}";
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/graphql"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return response.body();
    }
}
