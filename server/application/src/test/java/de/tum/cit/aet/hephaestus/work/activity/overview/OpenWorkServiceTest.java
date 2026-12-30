package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.StandingReview;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO.ReviewerState;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview.State;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class OpenWorkServiceTest extends BaseUnitTest {

    private static final Instant DAY = Instant.parse("2026-01-10T12:00:00Z");

    private final User ada = user(1, "Ada");
    private final User bob = user(2, "Bob");
    private final User cleo = user(3, "Cleo");
    private final User dan = user(4, "Dan");
    private final User zoe = user(5, "Zoe");

    @Test
    void shouldListReviewersByWhereTheyStandThenByName() {
        var reviews = List.of(
                review(1, zoe, State.APPROVED, DAY),
                review(2, bob, State.APPROVED, DAY),
                review(3, dan, State.CHANGES_REQUESTED, DAY),
                review(4, cleo, State.COMMENTED, DAY));

        assertThat(OpenWorkService.reviewersOf(page, ada, reviews, List.of(request(user(6, "Eve"), null)), false))
                .extracting(reviewer -> reviewer.user().displayName(), ReviewerDTO::state)
                .containsExactly(
                        tuple("Dan", ReviewerState.CHANGES_REQUESTED),
                        tuple("Bob", ReviewerState.APPROVED),
                        tuple("Zoe", ReviewerState.APPROVED),
                        tuple("Cleo", ReviewerState.COMMENTED),
                        tuple("Eve", ReviewerState.REQUESTED));
    }

    @Test
    void shouldLeaveOutTheAuthorWhoReviewedOrIsAsked() {
        var reviews = List.of(review(1, ada, State.COMMENTED, DAY));

        assertThat(OpenWorkService.reviewersOf(page, ada, reviews, List.of(request(ada, null)), false))
                .isEmpty();
        assertThat(OpenWorkService.reviewersOf(page, null, reviews, List.of(), false))
                .hasSize(1);
    }

    @Test
    void shouldShowTheReviewerAsRequestedWhenAReviewIsAskedAgainAfterTheyApproved() {
        var reviews = List.of(review(1, zoe, State.APPROVED, DAY));

        assertThat(OpenWorkService.reviewersOf(page, ada, reviews, List.of(request(zoe, null)), false))
                .extracting(reviewer -> reviewer.user().displayName(), ReviewerDTO::state)
                .containsExactly(tuple("Zoe", ReviewerState.REQUESTED));
    }

    @Test
    void shouldShowTheLatestVerdictWhenTheReviewerCommentedAfterIt() {
        var reviews = List.of(
                review(5, bob, State.COMMENTED, DAY.plusSeconds(120)),
                review(4, bob, State.APPROVED, DAY.plusSeconds(60)),
                review(3, bob, State.CHANGES_REQUESTED, DAY),
                review(2, zoe, State.COMMENTED, DAY.plusSeconds(60)),
                review(1, zoe, State.APPROVED, DAY));

        assertThat(OpenWorkService.reviewersOf(page, ada, reviews, List.of(), false))
                .extracting(reviewer -> reviewer.user().displayName(), ReviewerDTO::state)
                .containsExactly(tuple("Bob", ReviewerState.APPROVED), tuple("Zoe", ReviewerState.APPROVED));
    }

    @Test
    void shouldShowTheReviewOverTheRequestWhenGitLabStatedNoReviewerState() {
        var reviews = List.of(review(1, zoe, State.APPROVED, DAY));

        assertThat(OpenWorkService.reviewersOf(
                        page, ada, reviews, List.of(request(zoe, null), request(bob, null)), true))
                .extracting(reviewer -> reviewer.user().displayName(), ReviewerDTO::state)
                .containsExactly(tuple("Zoe", ReviewerState.APPROVED), tuple("Bob", ReviewerState.REQUESTED));
    }

    @Test
    void shouldTakeAnUndatedCurrentGitLabApprovalOverADatedReview() {
        var changesRequested = review(2, zoe, State.CHANGES_REQUESTED, DAY);
        var requests = List.of(request(zoe, null));

        assertThat(OpenWorkService.reviewersOf(
                        page, ada, List.of(review(1, zoe, State.APPROVED, null), changesRequested), requests, true))
                .extracting(ReviewerDTO::state)
                .containsExactly(ReviewerState.APPROVED);
        assertThat(OpenWorkService.reviewersOf(page, ada, List.of(changesRequested), requests, true))
                .as("the approval was withdrawn")
                .extracting(ReviewerDTO::state)
                .containsExactly(ReviewerState.CHANGES_REQUESTED);
    }

    @Test
    void shouldShowTheReviewerWhereGitLabSaysTheyStandWhateverTheyReviewed() {
        for (ReviewState stated : ReviewState.values()) {
            var expected = switch (stated) {
                case UNREVIEWED, REVIEW_STARTED, UNAPPROVED -> ReviewerState.REQUESTED;
                case REVIEWED -> ReviewerState.COMMENTED;
                case APPROVED -> ReviewerState.APPROVED;
                case REQUESTED_CHANGES -> ReviewerState.CHANGES_REQUESTED;
            };
            var earlier = stated == ReviewState.APPROVED ? State.CHANGES_REQUESTED : State.APPROVED;
            var requests = List.of(request(zoe, stated));

            assertThat(OpenWorkService.reviewersOf(page, ada, List.of(review(1, zoe, earlier, DAY)), requests, true))
                    .as("GitLab says %s after another review", stated)
                    .extracting(ReviewerDTO::state)
                    .containsExactly(expected);
            assertThat(OpenWorkService.reviewersOf(page, ada, List.of(), requests, true))
                    .as("GitLab says %s, and no review stands", stated)
                    .extracting(ReviewerDTO::state)
                    .containsExactly(expected);
        }
    }

    private final ScmReferences.Page page = Mockito.mock(
            ScmReferences.Page.class,
            invocation -> ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null)
                    .person("1", invocation.getArgument(2), invocation.getArgument(3), null));

    private static User user(long id, String name) {
        User user = new User();
        user.setId(id);
        user.setProviderId(1L);
        user.setLogin("login-" + id);
        user.setName(name);
        user.setAvatarUrl("https://example.com/" + id + ".png");
        user.setHtmlUrl("https://github.com/login-" + id);
        return user;
    }

    private static StandingReview review(long id, User reviewer, State state, @Nullable Instant submittedAt) {
        return new StandingReview() {
            @Override
            public Long getPullRequestId() {
                return 100L;
            }

            @Override
            public User getReviewer() {
                return reviewer;
            }

            @Override
            public State getState() {
                return state;
            }

            @Override
            public @Nullable Instant getSubmittedAt() {
                return submittedAt;
            }

            @Override
            public Long getId() {
                return id;
            }
        };
    }

    @Test
    void shouldKeepTheRequestAlongsideTheVerdictOnASourceThatListsBoth() {
        var reviews = List.of(review(1, zoe, State.APPROVED, DAY.plusSeconds(5)));
        assertThat(OpenWorkService.reviewersOf(page, ada, reviews, List.of(request(zoe, null)), true))
                .singleElement()
                .satisfies(reviewer -> {
                    assertThat(reviewer.state()).isEqualTo(ReviewerState.APPROVED);
                    assertThat(reviewer.requestedAt()).isEqualTo(DAY);
                    assertThat(reviewer.requestedBy()).isEqualTo(UserInfoDTO.fromUser(ada, page));
                });
    }

    private ReviewRequest request(User reviewer, @Nullable ReviewState stated) {
        return new ReviewRequest() {
            @Override
            public Long getPullRequestId() {
                return 100L;
            }

            @Override
            public User getReviewer() {
                return reviewer;
            }

            @Override
            public @Nullable ReviewState getReviewState() {
                return stated;
            }

            @Override
            public Instant getRequestedAt() {
                return DAY;
            }

            @Override
            public User getRequestedBy() {
                return ada;
            }
        };
    }
}
