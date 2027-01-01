package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.WorkActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubTimelineRecorderTest extends BaseUnitTest {
    private static final long SERVER = 1;
    private static final Instant FIRST = Instant.parse("2026-03-04T05:06:07Z");
    private static final Instant AGAIN = FIRST.plusSeconds(3600);

    private final WorkActors actors = mock(WorkActors.class);
    private final GitHubUserProcessor users = mock(GitHubUserProcessor.class);
    private final List<Object> events = new ArrayList<>();
    private final GitHubTimelineRecorder recorder = new GitHubTimelineRecorder(actors, users, events::add);
    private final PullRequest pull = new PullRequest();
    private final GitHubUserDTO author = person(4, "author");
    private final GitHubUserDTO reviewer = person(5, "reviewer");

    @BeforeEach
    void work() {
        var repository = new Repository();
        repository.setId(2L);
        repository.setServerId(SERVER);
        repository.setNameWithOwner("team/work");
        pull.setId(7L);
        pull.setNumber(3);
        pull.setTitle("Title");
        pull.setState(GitHubWork.State.OPEN);
        pull.setRepository(repository);
    }

    @Test
    void recordsARepeatedRequestOnceAndWithItsLastTime() {
        when(actors.personUndated(7, 5)).thenReturn(true);

        sync(asked(reviewer, null, FIRST), asked(reviewer, null, AGAIN));

        assertThat(events)
                .singleElement()
                .isInstanceOfSatisfying(ScmDomainEvent.PullRequestReviewRequested.class, event -> {
                    assertThat(event.reviewerId()).isEqualTo(5);
                    assertThat(event.askedAt()).isEqualTo(AGAIN);
                    assertThat(event.context().actorUserId()).isEqualTo(4);
                    assertThat(event.context().sourceKey()).isEqualTo("7:review_requested:person:5:" + AGAIN);
                });
    }

    @Test
    void recordsNothingForARequestThatAlreadyHasADate() {
        sync(asked(reviewer, null, FIRST), asked(null, 9L, FIRST));

        assertThat(events).isEmpty();
    }

    @Test
    void namesNoPersonForATeamAndKeepsTheRemovalOfARequest() {
        when(actors.teamUndated(7, SERVER, 9)).thenReturn(true);

        sync(asked(null, 9L, FIRST), new GitHubTimeline.RequestRemoved(reviewer, null, author, AGAIN));

        assertThat(events).hasSize(2);
        assertThat(events.getFirst())
                .isInstanceOfSatisfying(
                        ScmDomainEvent.PullRequestReviewRequestRemoved.class,
                        event -> assertThat(event.reviewerId()).isEqualTo(5));
        assertThat(events.getLast())
                .isInstanceOfSatisfying(
                        ScmDomainEvent.PullRequestReviewRequested.class,
                        event -> assertThat(event.reviewerId()).isNull());
    }

    @Test
    void recordsNothingAboutAnErasedReviewer() {
        when(users.findOrCreate(eq(reviewer), any())).thenReturn(null);

        sync(asked(reviewer, null, FIRST), new GitHubTimeline.RequestRemoved(reviewer, null, author, AGAIN));

        assertThat(events).isEmpty();
    }

    private void sync(GitHubTimeline.Act... acts) {
        recorder.record(
                pull,
                new GitHubTimeline(List.of(acts)),
                ProcessingContext.forSync(1L, pull.getRepository(), IdentityProviderType.GITHUB));
    }

    private GitHubTimeline.Act asked(@Nullable GitHubUserDTO person, @Nullable Long team, Instant at) {
        return new GitHubTimeline.Requested(person, team, author, at);
    }

    private GitHubUserDTO person(long id, String login) {
        var dto = new GitHubUserDTO(id, id, login, null, null, null, null);
        var user = new ProviderUser();
        user.setId(id);
        when(users.findOrCreate(eq(dto), any())).thenReturn(user);
        return dto;
    }
}
