package dev.rota.bootstrap;

import dev.rota.application.Roster;
import dev.rota.jobs.JobQueue;
import dev.rota.jobs.Jobs;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Async job endpoints (P14, profile {@code jobs}; rota.yaml {@code submitSolveJob}, {@code submitRepairJob},
 * {@code getJob}, {@code getJobDeadLetters}). Submits return 202 at once; poll GET /api/jobs/{id}.
 */
@RestController
@Profile("jobs")
@RequestMapping("/api/jobs")
public class JobsController {

    private final Jobs jobs;

    public JobsController(Jobs jobs) {
        this.jobs = jobs;
    }

    @PostMapping("/solve")
    public ResponseEntity<JobAccepted> solve(@RequestParam("fixture") @NotBlank @Size(max = RequestConstraints.FIXTURE_MAX) String fixture) {
        return accepted(jobs.submit(Roster.Operation.SOLVE, fixture));
    }

    @PostMapping("/repair")
    public ResponseEntity<JobAccepted> repair(@RequestParam("fixture") @NotBlank @Size(max = RequestConstraints.FIXTURE_MAX) String fixture) {
        return accepted(jobs.submit(Roster.Operation.REPAIR, fixture));
    }

    /** Messages that failed every attempt. Literal path, so it wins over /{id}. */
    @GetMapping("/dlq")
    public DeadLetters deadLetters() {
        return new DeadLetters(JobQueue.DEAD_LETTER_QUEUE, jobs.deadLetterDepth());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> get(@PathVariable("id") @Pattern(regexp = RequestConstraints.ID) String id) {
        return jobs.dossierJson(id)
                .<ResponseEntity<?>>map(json -> ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(json))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(new ErrorResponse(ErrorResponse.JOB_NOT_FOUND, "no job '" + id + "'")));
    }

    private static ResponseEntity<JobAccepted> accepted(String jobId) {
        return ResponseEntity.accepted().location(URI.create("/api/jobs/" + jobId)).body(new JobAccepted(jobId, "QUEUED"));
    }

    public record JobAccepted(String jobId, String status) {
    }

    public record DeadLetters(String queue, long depth) {
    }
}
