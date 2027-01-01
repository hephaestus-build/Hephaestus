package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the three system notes of a review decision may change. GitLab's own lists say who approved. */
class GitLabReviewDecisionsTest extends BaseUnitTest {
    private static final Instant READ_AT = Instant.parse("2026-04-15T08:00:00Z");
    private static final Instant LATER = READ_AT.plusSeconds(60);

    private final ReviewerRepository reviewers = mock(ReviewerRepository.class);
    private final GitLabReviewDecisions decisions = new GitLabReviewDecisions(reviewers);
    private final MergeRequest mergeRequest = new MergeRequest();
    private final ProviderUser person = new ProviderUser();
    private Reviewer reviewer;

    @BeforeEach
    void setUp() {
        mergeRequest.setId(1L);
        mergeRequest.setReviewersObservedAt(READ_AT);
        person.setId(9L);
        reviewer = new Reviewer(mergeRequest, person);
        when(reviewers.findById(new Reviewer.Id(1L, 9L))).thenReturn(Optional.of(reviewer));
    }

    /** GitLab writes such a note later than the approval, and its author may have acted again. */
    @ParameterizedTest
    @ValueSource(strings = {"approved this merge request", "unapproved this merge request"})
    void shouldOnlyAskForANewReadWhenALiveNoteTellsOfAnApproval(String body) {
        reviewer.setState(Reviewer.State.REVIEWED);

        assertThat(decisions.record(mergeRequest, person, body, LATER, true)).isTrue();
        assertThat(decisions.record(mergeRequest, person, body, LATER, false)).isFalse();

        assertState(Reviewer.State.REVIEWED, null);
        verifyNoInteractions(reviewers);
    }

    @Test
    void shouldDateTheRequestForChangesByItsNote() {
        reviewer.setState(Reviewer.State.REQUESTED_CHANGES);

        assertThat(record(LATER, false)).isFalse();

        assertState(Reviewer.State.REQUESTED_CHANGES, LATER);
    }

    @Test
    void shouldAskForAReadOnceWhenALiveRequestForChangesArrivesTwice() {
        reviewer.setState(Reviewer.State.APPROVED);

        assertThat(record(LATER, true)).isTrue();
        assertThat(record(LATER, true)).isFalse();

        assertState(Reviewer.State.REQUESTED_CHANGES, LATER);
    }

    /** The reviewer list was read after the note was written, so it knows better what stands. */
    @Test
    void shouldKeepTheStateOfALaterReadWhenAnOldRequestArrivesLive() {
        reviewer.setState(Reviewer.State.APPROVED);

        assertThat(record(READ_AT.minusSeconds(60), true)).isFalse();

        assertState(Reviewer.State.APPROVED, null);
    }

    /** A sync reads each note again, long after the reviewer acted anew. */
    @Test
    void shouldNotBringBackARequestForChangesWhenASyncReadsItsNote() {
        reviewer.setState(Reviewer.State.APPROVED);

        assertThat(record(LATER, false)).isFalse();

        assertState(Reviewer.State.APPROVED, null);
    }

    /** Somebody whom GitLab lists as no reviewer, or an erased person, gets no row from a note. */
    @Test
    void shouldMakeNoReviewerFromANote() {
        when(reviewers.findById(any())).thenReturn(Optional.empty());

        assertThat(record(LATER, false)).isFalse();
        assertThat(record(LATER, true)).isTrue();

        verify(reviewers, never()).save(any());
    }

    @Test
    void shouldKnowOnlyTheThreeNotesOfADecision() {
        assertThat(GitLabReviewDecisions.isDecision("requested changes")).isTrue();
        assertThat(GitLabReviewDecisions.isDecision("requested review from @jennifer.wagner"))
                .isFalse();
        assertThat(GitLabReviewDecisions.isDecision(null)).isFalse();
    }

    private boolean record(Instant at, boolean live) {
        return decisions.record(mergeRequest, person, "requested changes", at, live);
    }

    private void assertState(Reviewer.State state, @Nullable Instant at) {
        assertThat(reviewer.getState()).isEqualTo(state);
        assertThat(reviewer.getStateChangedAt()).isEqualTo(at);
    }
}
