package dev.rota.bootstrap;

import dev.rota.application.DownloadArtifact;
import dev.rota.application.ExportRoster;
import dev.rota.application.RosterArtifact;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Roster dossier export to S3 on LocalStack (P23, profile {@code aws}; rota.yaml {@code exportRoster},
 * {@code downloadArtifact}). Unknown roster -> 404 roster_not_found; unknown artifact -> 404
 * artifact_not_found; LocalStack down -> 503 artifact_store_unavailable (ApiExceptionHandler).
 */
@RestController
@Profile("aws")
@RequestMapping("/api")
public class ArtifactController {

    private final ExportRoster exportRoster;
    private final DownloadArtifact downloadArtifact;

    public ArtifactController(ExportRoster exportRoster, DownloadArtifact downloadArtifact) {
        this.exportRoster = exportRoster;
        this.downloadArtifact = downloadArtifact;
    }

    @PostMapping("/rosters/{id}/export")
    public ResponseEntity<RosterArtifact> export(@PathVariable("id") String id) {
        RosterArtifact artifact = exportRoster.export(id);
        return ResponseEntity.created(URI.create("/api/artifacts/" + artifact.artifactId() + "/download")).body(artifact);
    }

    @GetMapping("/artifacts/{id}/download")
    public DownloadArtifact.Download download(@PathVariable("id") String id) {
        return downloadArtifact.download(id);
    }
}
