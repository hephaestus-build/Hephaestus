package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class PullRequestBeforeTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void shouldGiveEveryChangeTheIdentityOfItsOwnWebhookWhenAReadShowsThemTogether() {
        var before = pull(GitHubWork.State.OPEN, false, true, "a");
        var now = pull(GitHubWork.State.MERGED, true, false, "b");
        now.setMergedAt(AT.minusSeconds(60));

        assertThat(events(before, now))
                .extracting(event -> ScmEventIdentity.of(event))
                .containsExactly(
                        "7:push:a..b",
                        "7:ready:2026-12-01T10:00:00Z",
                        "7:merged:2026-12-01T09:59:00Z",
                        "7:merged:2026-12-01T09:59:00Z");
    }

    @Test
    void shouldFindNothingWhenAReadOnlyFillsWhatACommentDidNotKnow() {
        assertThat(events(pull(GitHubWork.State.OPEN, false, true, "a"), pull(GitHubWork.State.OPEN, false, null, "a")))
                .isEmpty();
        assertThat(events(
                        pull(GitHubWork.State.OPEN, false, null, null), pull(GitHubWork.State.OPEN, false, true, "a")))
                .isEmpty();
        assertThat(events(
                        pull(GitHubWork.State.CLOSED, false, false, null),
                        pull(GitHubWork.State.MERGED, true, false, "a")))
                .isEmpty();
    }

    @Test
    void shouldFindNothingWhenASyncNamesTheMergeThatAWebhookStoredAsClosed() {
        assertThat(events(
                        pull(GitHubWork.State.CLOSED, true, false, "a"),
                        pull(GitHubWork.State.MERGED, true, false, "a")))
                .isEmpty();
    }

    private static List<ScmDomainEvent.PullRequestEvent> events(PullRequest before, PullRequest now) {
        return PullRequestBefore.of(before)
                .eventsUntil(now, EventContext.forSync(1L, null, IdentityProviderType.GITHUB, AT));
    }

    private static PullRequest pull(
            GitHubWork.State state, boolean merged, @Nullable Boolean draft, @Nullable String head) {
        var repository = new Repository();
        repository.setId(3L);
        repository.setName("work");
        repository.setNameWithOwner("team/work");
        var pull = new PullRequest();
        pull.setId(7L);
        pull.setNumber(1);
        pull.setTitle("Work");
        pull.setRepository(repository);
        pull.setState(state);
        pull.setMerged(merged);
        pull.setDraft(draft);
        pull.setHeadRefOid(head);
        pull.setUpdatedAt(AT);
        return pull;
    }
}
