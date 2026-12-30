package de.tum.cit.aet.hephaestus.work.provider.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GitHubSourceReaderTest extends BaseUnitTest {
    private final GitHubActivity activity = mock();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final GitHubSourceReader reader = new GitHubSourceReader(activity, mock(), mock(), mapper);

    @Test
    void refusesOtherWorkspacesAndUnprovenAudiencesBeforeLookingUpTheItem() {
        var item = new ItemRef(1, 2, ScmItemEvents.ISSUE, 3L, 4L, null, 5L, "GITHUB");
        for (var access : List.of(
                new SourceOperations.Access(2, 7, "review", "1", 1, "PERSONAL"),
                new SourceOperations.Access(1, 0, "review", "1", 1, "PERSONAL"),
                new SourceOperations.Access(1, 7, "review", "1", 1, "OPERATIONAL"),
                new SourceOperations.Access(1, 7, "review", "1", 1, "BOARD"))) {
            assertThat(reader.authorize(access, item, "version")).isEmpty();
        }
        verifyNoInteractions(activity);
    }

    @Test
    void preservesTheSubmittedRevisionWithoutDatingTheDismissal() {
        var submitted = Instant.parse("2026-01-02T03:04:05Z");
        var review = new GitHubActivity.Decision(
                11, "alice", 22, submitted, "b".repeat(40), PullRequestReview.State.APPROVED, true, "Reviewed");
        var snapshot = new GitHubActivity.Snapshot(
                new GitHubActivity.Origin(1, 2, 3, "example/repo", "main"),
                new ItemVersion("revision", null),
                review,
                new RepositoryReadAccess.Grant(submitted.plusSeconds(60), "grant"),
                "epoch",
                Set.of(),
                Set.of());
        var section = reader.sections(snapshot).getFirst();
        assertThat(section.scope()).isEqualTo("decisions");
        assertThat(section.status()).isEqualTo("partial");
        assertThat(section.omissions()).containsExactly("INCOMPLETE");
        var entry = section.entries().getFirst();
        assertThat(entry.side()).isNull();
        assertThat(entry.path()).isEqualTo("item/decisions.json");
        var decision = mapper.readTree(entry.text()).path("decisions").get(0);
        assertThat(decision.path("dismissed").asBoolean()).isTrue();
        assertThat(decision.path("commitId").asString()).isEqualTo("b".repeat(40));
        assertThat(decision.has("dismissedAt")).isFalse();
    }
}
