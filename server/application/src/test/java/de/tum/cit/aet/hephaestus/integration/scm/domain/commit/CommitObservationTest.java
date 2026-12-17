package de.tum.cit.aet.hephaestus.integration.scm.domain.commit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;

class CommitObservationTest extends BaseUnitTest {
    @Mock
    private CommitRepository commits;

    @ParameterizedTest
    @CsvSource({"false,0,0,0", "false,,0,", "false,3,0,3", "true,3,,"})
    void shouldKeepUnknownFileCountsDistinctFromZeroAndOmitFallbackStatistics(
            boolean fallback, @Nullable Integer files, @Nullable Integer lines, @Nullable Integer expectedFiles) {
        var push = new CommitObservation(
                7L,
                "sha",
                "Subject",
                null,
                "https://example.com/commit/sha",
                Instant.EPOCH,
                Instant.EPOCH,
                new CommitObservation.Actor(1L, "author@example.com"),
                new CommitObservation.Actor(null, "committer@example.com"));

        push.storePush(commits, fallback, files);

        verify(commits)
                .upsertCommit(
                        eq("sha"),
                        eq("Subject"),
                        eq(null),
                        eq("https://example.com/commit/sha"),
                        eq(Instant.EPOCH),
                        eq(Instant.EPOCH),
                        eq(lines),
                        eq(lines),
                        eq(expectedFiles),
                        any(Instant.class),
                        eq(7L),
                        eq(1L),
                        eq(null),
                        eq("author@example.com"),
                        eq("committer@example.com"),
                        eq(null),
                        eq(false));
    }
}
