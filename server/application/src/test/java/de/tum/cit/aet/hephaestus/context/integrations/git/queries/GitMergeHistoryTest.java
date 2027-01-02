package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitHistory.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitMergeHistory.Merge;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class GitMergeHistoryTest {
    private static final RepositoryKey REPOSITORY = new RepositoryKey(1, 2);
    private static final Entry FIRST = new Entry("one", "First", Instant.EPOCH, List.of("base"));
    private static final Entry LAST = new Entry("two", "Second", Instant.EPOCH.plusSeconds(1), List.of("one"));
    private final GitHistory history = mock();
    private final GitMergeHistory merges = new GitMergeHistory(history);

    private Map<String, String> counts(Stream<Merge> changes) {
        var rows = changes.iterator();
        return merges.counts(() -> rows.hasNext() ? rows.next() : null);
    }

    private static Merge merge(String landed) {
        return new Merge(REPOSITORY, "base", "two", landed, null);
    }

    private void twoCommits() {
        when(history.nonMergeCommits(REPOSITORY, "base", "two", 1000)).thenReturn(List.of(LAST, FIRST));
    }

    private Merge landed(String sha, String title, Instant authoredAt, String... parents) {
        when(history.commit(REPOSITORY, sha)).thenReturn(new Entry(sha, title, authoredAt, List.of(parents)));
        return merge(sha);
    }

    @Test
    void countsRebasesAsKeptAndRecognizesASquashFollowedByAMerge() {
        twoCommits();
        var rebased = landed("rebase", LAST.headline(), LAST.authoredAt(), "rebased-first");
        var sameSubject = landed("same-title", LAST.headline(), FIRST.authoredAt(), "target");
        var sameDate = landed("same-date", "Combined", LAST.authoredAt(), "target");
        var normal = landed("merge", "Merge", Instant.EPOCH, "target", "two");
        var combined = landed("squash-merge", "Merge", Instant.EPOCH, "target", "squash");
        assertThat(counts(Stream.of(merge("two"), rebased, sameSubject, sameDate, normal, combined)))
                .containsEntry("recentMerges", "6")
                .containsEntry("recentSquashMerges", "3");
    }

    @Test
    void aFastForwardNeedsProofThatTheTargetContainsTheHead() {
        twoCommits();
        var fastForward = new Merge(REPOSITORY, "base", "two", null, "main");
        assertThat(counts(Stream.of(fastForward))).isEmpty();
        when(history.reachable(REPOSITORY, "two", "main")).thenReturn(false);
        assertThat(counts(Stream.of(fastForward))).isEmpty();
        when(history.reachable(REPOSITORY, "two", "main")).thenReturn(true);
        assertThat(counts(Stream.of(fastForward)))
                .containsEntry("recentMerges", "1")
                .containsEntry("recentSquashMerges", "0");
    }

    @Test
    void countsOnlyTheFirstTenProvenMultiCommitMerges() {
        twoCommits();
        when(history.nonMergeCommits(REPOSITORY, "base", "one", 1000)).thenReturn(List.of(FIRST));
        var one = new Merge(REPOSITORY, "base", "one", "one", null);
        var unknown = new Merge(REPOSITORY, "missing", "two", "two", null);
        var blank = landed("blank", "", Instant.EPOCH, "target");
        var squash = landed("squash", "Combined", Instant.EPOCH, "target");
        var recent = Stream.of(unknown, one, merge("missing"), blank, squash);
        var older = Stream.concat(Stream.generate(() -> merge("two")).limit(9), Stream.of(squash));
        assertThat(counts(Stream.concat(recent, older)))
                .containsEntry("recentMerges", "10")
                .containsEntry("recentSquashMerges", "1");
    }
}
