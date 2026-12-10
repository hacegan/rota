package dev.rota.application;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P23 ExportRoster / DownloadArtifact against in-memory fakes (no S3, no Spring). */
class ArtifactUseCasesTest {

    private static final Roster ROSTER = new Roster("r-1", "mini", Roster.Operation.SOLVE, ZoneId.of("Europe/Istanbul"),
            new RosterPlan(new RosterPlan.ScoreSummary(0, 0, -3), List.of(), List.of(), List.of(), List.of()));

    private final FakeStore store = new FakeStore();
    private final Map<String, Roster> stored = new HashMap<>(Map.of(ROSTER.id(), ROSTER));
    private final RosterRepository rosters = new RosterRepository() {
        @Override
        public String nextId() {
            return "unused";
        }

        @Override
        public void save(Roster roster) {
            throw new AssertionError("export must not write rosters");
        }

        @Override
        public Optional<Roster> findById(String id) {
            return Optional.ofNullable(stored.get(id));
        }
    };
    private final ExportRoster export = new ExportRoster(rosters, store, r -> ("{\"id\":\"" + r.id() + "\"}").getBytes());

    @Test
    void exportWritesTheDossierUnderAFreshArtifactKey() {
        RosterArtifact artifact = export.export("r-1");

        assertEquals("r-1", artifact.rosterId());
        assertEquals(RosterArtifact.keyFor(artifact.artifactId()), artifact.key());
        assertTrue(artifact.key().startsWith(RosterArtifact.KEY_PREFIX));
        assertArrayEquals("{\"id\":\"r-1\"}".getBytes(), store.objects.get(artifact.key()));
        assertEquals(store.objects.get(artifact.key()).length, artifact.sizeBytes());
        assertEquals(ExportRoster.CONTENT_TYPE, store.contentTypes.get(artifact.key()));
    }

    @Test
    void exportOfAMissingRosterIsNotFoundAndWritesNothing() {
        assertThrows(RosterNotFoundException.class, () -> export.export("nope"));
        assertThrows(RosterNotFoundException.class, () -> export.export(null));
        assertTrue(store.objects.isEmpty());
    }

    @Test
    void storeFailurePropagatesAndLeavesTheRosterAlone() {
        store.down = true;
        ArtifactStoreException e = assertThrows(ArtifactStoreException.class, () -> export.export("r-1"));
        assertEquals("store down", e.getMessage());
        assertSame(ROSTER, rosters.findById("r-1").orElseThrow());
    }

    @Test
    void downloadPresignsOnlyKnownArtifactIds() {
        RosterArtifact artifact = export.export("r-1");
        DownloadArtifact download = new DownloadArtifact(store, Duration.ofMinutes(5));

        DownloadArtifact.Download d = download.download(artifact.artifactId());
        assertEquals(artifact.key(), d.key());
        assertEquals("http://store/" + artifact.key(), d.url());
        assertEquals(300, d.expiresInSeconds());

        assertThrows(ArtifactNotFoundException.class, () -> download.download("00000000-0000-0000-0000-000000000000"));
        assertThrows(ArtifactNotFoundException.class, () -> download.download("../r-1"));
        assertThrows(ArtifactNotFoundException.class, () -> download.download(artifact.artifactId().toUpperCase()));
        assertThrows(ArtifactNotFoundException.class, () -> download.download(null));
        assertEquals(1, store.presigned.get());
    }

    private static final class FakeStore implements ArtifactStore {
        final Map<String, byte[]> objects = new HashMap<>();
        final Map<String, String> contentTypes = new HashMap<>();
        final AtomicInteger presigned = new AtomicInteger();
        boolean down;

        @Override
        public void put(String key, byte[] content, String contentType) {
            if (down) {
                throw new ArtifactStoreException("store down", new RuntimeException("connection refused"));
            }
            objects.put(key, content.clone());
            contentTypes.put(key, contentType);
        }

        @Override
        public Optional<URI> presignedGet(String key, Duration validity) {
            if (!objects.containsKey(key)) {
                return Optional.empty();
            }
            presigned.incrementAndGet();
            return Optional.of(URI.create("http://store/" + key));
        }
    }
}
