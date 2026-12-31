package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Note;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ReviewerRepository;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Position;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.ReviewState;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Side;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class GitLabStoredChangeTest extends BaseUnitTest {
    private static final Instant APPROVED = Instant.parse("2026-05-01T10:00:00Z");
    private static final String HEAD = "a".repeat(40);

    @Mock
    private GitLabIssueRepository issues;

    @Mock
    private ApprovalRepository approvals;

    @Mock
    private ReviewerRepository reviewers;

    @Mock
    private NoteRepository notes;

    @InjectMocks
    private GitLabStoredChange stored;

    @Test
    void shouldKeepAWithdrawnApprovalAndARequestForChangesThatHasNoItem() {
        var mergeRequest = new MergeRequest();
        mergeRequest.setId(3L);
        var approval = new Approval();
        approval.setId(20L);
        approval.setUser(person(7));
        approval.setApprovedAt(APPROVED);
        approval.setWithdrawnAt(APPROVED.plusSeconds(60));
        var asked = new Reviewer(mergeRequest, person(8));
        asked.setState(Reviewer.State.UNREVIEWED);
        var refused = new Reviewer(mergeRequest, person(7));
        refused.setState(Reviewer.State.REQUESTED_CHANGES);
        refused.setStateChangedAt(APPROVED.plusSeconds(60));
        when(approvals.findByMergeRequest_Id(3)).thenReturn(List.of(approval));
        when(reviewers.findByMergeRequest_Id(3)).thenReturn(List.of(refused, asked));

        assertThat(stored.discussion(mergeRequest).reviews())
                .extracting(StoredReview::id, StoredReview::state, StoredReview::dismissed)
                .containsExactly(
                        tuple(20L, ReviewState.APPROVED, true), tuple(null, ReviewState.CHANGES_REQUESTED, false));
    }

    @Test
    void shouldGiveTheLinesOfTheSideThatTheNoteStandsOn() {
        var note = new Note();
        note.setOldPath("src/Old.java");
        note.setNewPath("src/New.java");
        note.setCommitSha(HEAD);
        note.setNewLine(12);
        note.setLineRange(Map.of("start", Map.of("new_line", 9)));
        assertThat(GitLabStoredChange.position(note))
                .isEqualTo(new Position("src/New.java", HEAD, 9, 12, Side.RIGHT, Side.RIGHT));

        note.setLineRange(Map.of("start", Map.of("old_line", 40)));
        assertThat(GitLabStoredChange.position(note))
                .isEqualTo(new Position("src/New.java", HEAD, null, 12, null, Side.RIGHT));

        // A later push dropped the line.
        note.setNewLine(null);
        assertThat(GitLabStoredChange.position(note)).isNull();
    }

    private static User person(long id) {
        var user = new User();
        user.setId(id);
        user.setNativeId(id);
        return user;
    }
}
