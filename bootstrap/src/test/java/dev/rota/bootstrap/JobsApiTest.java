package dev.rota.bootstrap;

import dev.rota.application.Roster;
import dev.rota.jobs.JobProcessor;
import dev.rota.jobs.JobQueue;
import dev.rota.jobs.JobStore;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P14 async jobs, profile {@code jobs} only (rosters in memory): real RabbitMQ + MongoDB (Testcontainers).
 *
 * <ol>
 *   <li>enqueue -> consumer processes -> dossier stored in MongoDB;</li>
 *   <li>duplicate delivery of a finished job -> no second processing;</li>
 *   <li>failing job -> 3 attempts -> dead-lettered to rota.jobs.dlq (depth via GET /api/jobs/dlq);</li>
 *   <li>GET /api/jobs/{id} returns status and the result dossier.</li>
 * </ol>
 *
 * Expected solver outcomes are the ones RosterApiTest already asserts: mini hard 0 and fully
 * assigned; sick repair hard 0 with exactly one change S06#0 E2 -> E3.
 */
@SpringBootTest
@ActiveProfiles("jobs")
class JobsApiTest {

    /** Must match VERSIONS.md and platform/compose/*.yml (checked by verify_p14). */
    static final String MONGO_IMAGE = "mongo:9.0.8";
    static final String RABBITMQ_IMAGE = "rabbitmq:4.4.1-management";
    static final Duration JOB_TIMEOUT = Duration.ofSeconds(120);

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> MONGO = new GenericContainer<>(DockerImageName.parse(MONGO_IMAGE))
            .withExposedPorts(27017)
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(3)));

    @SuppressWarnings("resource")
    static final GenericContainer<?> RABBITMQ = new GenericContainer<>(DockerImageName.parse(RABBITMQ_IMAGE))
            .withEnv("RABBITMQ_DEFAULT_USER", "rota")
            .withEnv("RABBITMQ_DEFAULT_PASS", "rota-test-only")
            .withExposedPorts(5672)
            // UNVERIFIED (QUESTIONS.md P14 M4): startup log line of the 4.x image
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1).withStartupTimeout(Duration.ofMinutes(3)));

    static {
        MONGO.start();
        RABBITMQ.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.jobs.mongo-uri", () -> "mongodb://" + MONGO.getHost() + ":" + MONGO.getMappedPort(27017));
        registry.add("rota.jobs.mongo-database", () -> "rota_jobs_test");
        registry.add("rota.jobs.rabbit.host", RABBITMQ::getHost);
        registry.add("rota.jobs.rabbit.port", () -> RABBITMQ.getMappedPort(5672));
        registry.add("rota.jobs.rabbit.username", () -> "rota");
        registry.add("rota.jobs.rabbit.password", () -> "rota-test-only");
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JobStore jobStore;

    @Autowired
    private JobQueue jobQueue;

    @Autowired
    private JobProcessor jobProcessor;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    // --- test 1 ---------------------------------------------------------------------------------

    @Test
    void enqueuedJobIsProcessedAndDossierStored() throws Exception {
        String jobId = submit("solve", "mini");

        Document job = awaitStatus(jobId, JobStore.SUCCEEDED);
        assertEquals(jobId, job.getString("jobId"));
        assertEquals("mini", job.getString("fixture"));
        assertEquals("SOLVE", job.getString("operation"));
        assertEquals(1, job.getInteger("attempts"));
        assertNotNull(job.getString("rosterId"));
        assertEquals(0L, job.get("score", Document.class).getLong("hard"));
        assertFalse(job.getList("assignments", Document.class).isEmpty());
        assertTrue(job.getList("unassigned", Document.class).isEmpty());
        assertTrue(job.getList("changes", Document.class).isEmpty());
        for (String time : List.of("createdAt", "startedAt", "finishedAt")) {
            assertNotNull(Instant.parse(job.getString(time)), time);
        }
    }

    // --- test 2 ---------------------------------------------------------------------------------

    @Test
    void duplicateDeliveryIsNotProcessedAgain() throws Exception {
        String jobId = submit("solve", "mini");
        Document done = awaitStatus(jobId, JobStore.SUCCEEDED);
        long skippedBefore = jobProcessor.duplicatesSkipped();

        // the same message twice more: same body, same messageId
        jobQueue.publish(jobId);
        jobQueue.publish(jobId);
        await(() -> jobProcessor.duplicatesSkipped() >= skippedBefore + 2, Duration.ofSeconds(60), "duplicates consumed");

        Document after = jobStore.find(jobId).orElseThrow();
        assertEquals(JobStore.SUCCEEDED, after.getString("status"));
        assertEquals(1, after.getInteger("attempts"), "processed exactly once");
        assertEquals(done.getString("finishedAt"), after.getString("finishedAt"));
        assertEquals(done.getString("rosterId"), after.getString("rosterId"));
    }

    // --- test 3 ---------------------------------------------------------------------------------

    @Test
    void failingJobIsRetriedThenDeadLettered() throws Exception {
        long depthBefore = jobQueue.deadLetterDepth();
        // a job the API would refuse: stored directly, so every attempt fails in the consumer
        String jobId = UUID.randomUUID().toString();
        jobStore.create(jobId, "no-such-fixture", Roster.Operation.SOLVE, Instant.now());
        jobQueue.publish(jobId);

        Document failed = awaitStatus(jobId, JobStore.FAILED);
        assertEquals(3, failed.getInteger("attempts"), "max attempts");
        assertTrue(failed.getString("error").contains("no-such-fixture"), failed.getString("error"));
        await(() -> jobQueue.deadLetterDepth() == depthBefore + 1, Duration.ofSeconds(30), "message in rota.jobs.dlq");

        mockMvc.perform(get("/api/jobs/dlq"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queue").value(JobQueue.DEAD_LETTER_QUEUE))
                .andExpect(jsonPath("$.depth").value((int) (depthBefore + 1)));
    }

    // --- test 4 ---------------------------------------------------------------------------------

    @Test
    void getJobReturnsStatusAndResult() throws Exception {
        String jobId = submit("repair", "sick");
        awaitStatus(jobId, JobStore.SUCCEEDED);

        mockMvc.perform(get("/api/jobs/" + jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(jobId))
                .andExpect(jsonPath("$._id").doesNotExist())
                .andExpect(jsonPath("$.fixture").value("sick"))
                .andExpect(jsonPath("$.operation").value("REPAIR"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.attempts").value(1))
                .andExpect(jsonPath("$.rosterId").isNotEmpty())
                .andExpect(jsonPath("$.score.hard").value(0))
                .andExpect(jsonPath("$.score.feasible").value(true))
                .andExpect(jsonPath("$.assignments", not(empty())))
                .andExpect(jsonPath("$.unassigned").isArray())
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].seatId").value("S06#0"))
                .andExpect(jsonPath("$.changes[0].before").value("E2"))
                .andExpect(jsonPath("$.changes[0].after").value("E3"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.startedAt").isNotEmpty())
                .andExpect(jsonPath("$.finishedAt").isNotEmpty());

        mockMvc.perform(get("/api/jobs/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("job_not_found"));
        // validated before anything is queued, with the same errors as the synchronous endpoints
        mockMvc.perform(post("/api/jobs/solve").param("fixture", "sick"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_fixture"));
        mockMvc.perform(post("/api/jobs/repair"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("missing_parameter"));
    }

    // --- helpers --------------------------------------------------------------------------------

    private String submit(String operation, String fixture) throws Exception {
        MvcResult accepted = mockMvc.perform(post("/api/jobs/" + operation).param("fixture", fixture))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", startsWith("/api/jobs/")))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.jobId").isNotEmpty())
                .andReturn();
        String location = accepted.getResponse().getHeader("Location");
        assertNotNull(location);
        return location.substring(location.lastIndexOf('/') + 1);
    }

    private Document awaitStatus(String jobId, String expected) throws InterruptedException {
        Document[] job = new Document[1];
        await(() -> {
            job[0] = jobStore.find(jobId).orElse(null);
            return job[0] != null && expected.equals(job[0].getString("status"));
        }, JOB_TIMEOUT, "job " + jobId + " " + expected);
        return job[0];
    }

    private static void await(BooleanSupplier condition, Duration timeout, String what) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("timed out waiting for: " + what);
    }
}
