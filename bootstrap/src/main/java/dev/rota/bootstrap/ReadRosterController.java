package dev.rota.bootstrap;

import dev.rota.application.RosterNotFoundException;
import dev.rota.projection.ReadRosters;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * CQRS read endpoint (P12, profile {@code projection}; rota.yaml {@code getReadRoster}). Returns the
 * read model JSON as stored/cached, so a cache hit never touches PostgreSQL or a JSON mapper.
 * Eventually consistent: a roster appears here once its event was projected.
 */
@RestController
@Profile("projection")
@RequestMapping("/api/read/rosters")
public class ReadRosterController {

    private final ReadRosters readRosters;

    public ReadRosterController(ReadRosters readRosters) {
        this.readRosters = readRosters;
    }

    @GetMapping("/{id}")
    public ResponseEntity<String> get(@PathVariable("id") String id) {
        return readRosters.find(id)
                .map(json -> ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(json))
                .orElseThrow(() -> new RosterNotFoundException(id));
    }
}
