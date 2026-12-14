package dev.rota.bootstrap;

import dev.rota.saga.PublishRepairSaga;
import dev.rota.saga.Sagas;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Saga endpoints (P15, profile {@code saga}; rota.yaml {@code startPublishRepairSaga}, {@code getSaga}).
 * The saga runs in the background; poll GET /api/sagas/{id} for status and step history.
 */
@RestController
@Profile("saga")
@RequestMapping("/api/sagas")
public class SagaController {

    private final Sagas sagas;

    public SagaController(Sagas sagas) {
        this.sagas = sagas;
    }

    @PostMapping("/publish-repair")
    public ResponseEntity<SagaAccepted> publishRepair(@RequestParam("fixture") @NotBlank @Size(max = RequestConstraints.FIXTURE_MAX) String fixture) {
        String sagaId = sagas.startPublishRepair(fixture);
        return ResponseEntity.accepted().location(URI.create("/api/sagas/" + sagaId))
                .body(new SagaAccepted(sagaId, PublishRepairSaga.RUNNING));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> get(@PathVariable("id") @Pattern(regexp = RequestConstraints.ID) String id) {
        return sagas.find(id)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(new ErrorResponse(ErrorResponse.SAGA_NOT_FOUND, "no saga '" + id + "'")));
    }

    public record SagaAccepted(String sagaId, String status) {
    }
}
