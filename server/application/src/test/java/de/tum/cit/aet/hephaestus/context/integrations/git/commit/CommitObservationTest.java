package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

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
    @CsvSource({"false,0,0", "false,,0", "false,3,3", "true,3,0"})
    void shouldPassTheFileCountOfAPushExceptOnFallback(boolean fallback, @Nullable Integer files, int expectedFiles) {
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

        verify(commits).upsertPushedCommit(eq(push), eq(expectedFiles), any(Instant.class));
    }
}
