package dev.rota.bootstrap;

import dev.rota.search.RosterSearch;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/**
 * Search endpoints (P13, profile {@code search}; rota.yaml {@code searchRosters}, {@code reindexSearch}).
 * Results are eventually consistent: a roster is searchable once its event was indexed.
 */
@RestController
@Profile("search")
@RequestMapping("/api/search")
public class SearchController {

    private final RosterSearch rosterSearch;

    public SearchController(RosterSearch rosterSearch) {
        this.rosterSearch = rosterSearch;
    }

    /** All parameters optional; from/to are ISO-8601 date-times with offset, for example 2026-11-23T07:00+03:00. */
    @GetMapping("/rosters")
    public ResponseEntity<?> search(@RequestParam(name = "q", required = false) String q,
                                    @RequestParam(name = "employeeId", required = false) String employeeId,
                                    @RequestParam(name = "from", required = false) String from,
                                    @RequestParam(name = "to", required = false) String to) {
        OffsetDateTime fromTime;
        OffsetDateTime toTime;
        try {
            fromTime = from == null || from.isBlank() ? null : OffsetDateTime.parse(from);
            toTime = to == null || to.isBlank() ? null : OffsetDateTime.parse(to);
        } catch (DateTimeParseException e) {
            return invalid("'from' and 'to' must be ISO-8601 date-times with offset, e.g. 2026-11-23T07:00+03:00");
        }
        if (fromTime != null && toTime != null && !fromTime.isBefore(toTime)) {
            return invalid("'from' must be before 'to'");
        }
        return json(rosterSearch.search(q, employeeId, fromTime, toTime));
    }

    /** Drops rota-rosters and rebuilds it from the read model (read_roster). */
    @PostMapping("/reindex")
    public ResponseEntity<String> reindex() {
        return json("{\"indexed\":" + rosterSearch.reindex() + "}");
    }

    private static ResponseEntity<String> json(String body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static ResponseEntity<ErrorResponse> invalid(String message) {
        return ResponseEntity.badRequest().body(new ErrorResponse(ErrorResponse.INVALID_PARAMETER, message));
    }
}
