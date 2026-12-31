package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.GitLabDiscussionWriter.Stored;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.GitLabNoteProcessor.NoteData;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.GitLabNoteProcessor.Outcome;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabReviewDecisions;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ReviewThreadChangedEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** How a read discussion becomes notes and a resolution, with GitLab's fields as its GraphQL answers give them. */
class GitLabDiscussionWriterTest extends BaseUnitTest {
    private static final long PROVIDER_ID = 2L;
    private static final long PROJECT_ID = 7L;
    private static final long ROW = 12L;
    private static final long NATIVE_ID = 343_218L;
    private static final long SCOPE_ID = 100L;
    private static final long ERASED = 90_001L;
    private static final long REVIEWER = 90_002L;
    private static final String DISCUSSION = "gid://gitlab/Discussion/a1";
    private static final String HEAD = "b".repeat(40);
    private static final Instant READ_AT = Instant.parse("2026-04-16T10:00:00Z");
    private static final Instant RESOLVED_AT = Instant.parse("2026-04-16T09:30:00Z");

    private final MergeRequestRepository mergeRequests = mock(MergeRequestRepository.class);
    private final GitLabIssueRepository issues = mock(GitLabIssueRepository.class);
    private final DiscussionRepository discussions = mock(DiscussionRepository.class);
    private final NoteRepository storedNotes = mock(NoteRepository.class);
    private final GitLabNoteProcessor notes = mock(GitLabNoteProcessor.class);
    private final GitLabReviewDecisions decisions = mock(GitLabReviewDecisions.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final List<Object> events = new ArrayList<>();
    private final GitLabDiscussionWriter writer = new GitLabDiscussionWriter(
            mergeRequests, issues, discussions, storedNotes, notes, decisions, items, events::add);

    private final Project project = new Project();
    private final MergeRequest mergeRequest = new MergeRequest();
    private final User reviewer = person(41L, REVIEWER);

    @BeforeEach
    void setUp() {
        project.setId(PROJECT_ID);
        project.setProviderId(PROVIDER_ID);
        project.setPathWithNamespace("group/project");
        mergeRequest.setId(ROW);
        mergeRequest.setNativeId(NATIVE_ID);
        mergeRequest.setIid(3);
        mergeRequest.setProviderId(PROVIDER_ID);
        mergeRequest.setProject(project);
        when(mergeRequests.lockById(ROW)).thenReturn(Optional.of(mergeRequest));
        when(mergeRequests.lock(PROJECT_ID, 3)).thenReturn(Optional.of(mergeRequest));
        when(discussions.save(any(Discussion.class))).thenAnswer(call -> call.getArgument(0));
        when(notes.erased(PROVIDER_ID, ERASED)).thenReturn(true);
        when(notes.isErased(any(), eq(PROVIDER_ID)))
                .thenAnswer(call -> ("gid://gitlab/User/" + ERASED)
                        .equals(call.<GitLabUserLookup>getArgument(0).globalId()));
        when(notes.findOrCreateUser(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(reviewer);
        when(notes.findOrCreateAuthor(any(), eq(PROVIDER_ID))).thenReturn(reviewer);
    }

    // The notes

    @Test
    void shouldGiveEveryNoteThePlaceWhereTheDiscussionStarted() {
        answers(Outcome.STORED, Outcome.STORED);

        assertThat(store(note(601, REVIEWER, position()), note(602, REVIEWER, null)))
                .isEqualTo(new Stored(2, 0));

        assertThat(handedOver())
                .extracting(NoteData::position)
                .containsOnly(new NotePosition("src/App.java", "src/App.java", null, 12, HEAD, null));
        assertThat(handedOver()).extracting(NoteData::discussionId).containsOnly(DISCUSSION);
        assertThat(starts()).containsExactly(true, false);
    }

    /** An erased person's new note is stored nowhere, so the reply is the first note and starts the review (#6206). */
    @Test
    void shouldLetTheReplyStartTheDiscussionWhenNothingOfAnErasedPersonIsStored() {
        when(notes.storeRead(any(), any(), any(), anyBoolean(), any(), any()))
                .thenReturn(new GitLabNoteProcessor.Result(Outcome.WITHHELD, null))
                .thenReturn(new GitLabNoteProcessor.Result(Outcome.STORED, new Note()));

        assertThat(store(note(601, ERASED, position()), note(602, REVIEWER, null)))
                .isEqualTo(new Stored(1, 0));

        assertThat(starts()).containsExactly(true, true);
        assertThat(handedOver()).extracting(NoteData::authorId).containsExactly(ERASED, REVIEWER);
    }

    /** A stored note of an erased person keeps its place, so the reply to it starts no review, as on the webhook. */
    @Test
    void shouldKeepAWithheldNoteAsTheStartWhenItIsStored() {
        answers(Outcome.WITHHELD, Outcome.STORED);

        assertThat(store(note(601, ERASED, position()), note(602, REVIEWER, null)))
                .isEqualTo(new Stored(1, 0));

        assertThat(starts()).containsExactly(true, false);
    }

    @Test
    void shouldCountANoteAsMissedWhenItIsRefusedOrNamesNoId() {
        when(notes.storeRead(any(), any(), any(), anyBoolean(), any(), any()))
                .thenReturn(new GitLabNoteProcessor.Result(Outcome.REFUSED, null));
        var unnamed = note(602, REVIEWER, null);
        unnamed.put("id", "not-a-gid");

        assertThat(store(note(601, REVIEWER, position()), unnamed)).isEqualTo(new Stored(0, 2));
    }

    @Test
    void shouldNotStoreAnInternalNote() {
        var hidden = note(601, REVIEWER, position());
        hidden.put("internal", true);

        assertThat(store(hidden)).isEqualTo(new Stored(0, 0));

        verify(notes, never()).storeRead(any(), any(), any(), anyBoolean(), any(), any());
    }

    /** Only an answer that says of the note that it is public, read at the stored head, may carry out a lost command. */
    @Test
    void shouldLetOnlyAStatedPublicNoteRecoverACommand() {
        answers(Outcome.STORED, Outcome.STORED);
        var unstated = note(602, REVIEWER, null);
        unstated.remove("internal");

        store(note(601, REVIEWER, null), unstated);

        var reads = ArgumentCaptor.forClass(CommentRead.class);
        verify(notes, times(2)).storeRead(any(), any(), any(), anyBoolean(), any(), reads.capture());
        assertThat(reads.getAllValues())
                .containsExactly(new CommentRead(HEAD, true, 1L), new CommentRead(HEAD, false, 1L));
    }

    @Test
    void shouldRecordADecisionFromItsSystemNoteAsReplayed() {
        var decision = note(4_538_627, REVIEWER, null);
        decision.put("system", true);
        decision.put("body", "requested changes");

        store(decision);

        verify(decisions)
                .record(mergeRequest, reviewer, "requested changes", Instant.parse("2026-04-15T08:23:58.766Z"), false);
        verify(notes, never()).storeRead(any(), any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void shouldRecordNoDecisionOfAnErasedPersonNorFromAnotherSystemNote() {
        var erased = note(1, ERASED, null);
        erased.put("system", true);
        erased.put("body", "requested changes");
        var other = note(2, REVIEWER, null);
        other.put("system", true);
        other.put("body", "requested review from @jennifer.wagner");

        store(erased, other);

        verifyNoInteractions(decisions);
    }

    @Test
    void shouldCountEveryNoteOfAnIssueThatIsGoneAsMissed() {
        when(issues.lockById(8L)).thenReturn(Optional.empty());

        assertThat(writer.store(List.of(ReadNote.from(note(601, REVIEWER, null))), 8L, SCOPE_ID))
                .isEqualTo(new Stored(0, 1));
    }

    @Test
    void shouldStoreThePublicNotesOfAnIssue() {
        var issue = new GitLabIssue();
        issue.setId(8L);
        issue.setProject(project);
        when(issues.lockById(8L)).thenReturn(Optional.of(issue));
        answers(Outcome.STORED);
        var hidden = note(602, REVIEWER, null);
        hidden.put("internal", true);

        var page = List.of(ReadNote.from(note(601, REVIEWER, null)), ReadNote.from(hidden));
        assertThat(writer.store(page, 8L, SCOPE_ID)).isEqualTo(new Stored(1, 0));

        verify(notes).storeRead(any(), eq(issue), any(), eq(false), any(), eq(CommentRead.UNCONFIRMED));
    }

    // Whether a discussion is resolved

    @Test
    void shouldResolveADiscussionAndReopenItFromLaterReads() {
        assertThat(record(READ_AT, resolved(REVIEWER, RESOLVED_AT))).isTrue();

        Discussion created = saved();
        assertThat(created.getNativeId()).isEqualTo(DISCUSSION);
        assertThat(created.getResolved()).isTrue();
        assertThat(created.getResolvedBy()).isSameAs(reviewer);
        assertThat(created.getResolvedAt()).isEqualTo(RESOLVED_AT);
        assertThat(created.getResolutionChangedAt()).isEqualTo(RESOLVED_AT);

        when(discussions.find(ROW, DISCUSSION)).thenReturn(Optional.of(created));
        Instant later = READ_AT.plusSeconds(60);
        assertThat(record(later, read(false, null, null, note(601, REVIEWER, position()))))
                .isTrue();

        assertThat(created.getResolved()).isFalse();
        assertThat(created.getResolvedBy()).isNull();
        assertThat(created.getResolvedAt()).isNull();
        assertThat(created.getResolutionChangedAt()).isEqualTo(later);
    }

    @Test
    void shouldPublishTheChangeToEveryWorkspaceThatImportsTheMergeRequest() {
        var item = mock(DiscussionRepository.OnItem.class);
        when(item.getWorkspaceId()).thenReturn(5L);
        when(item.getItemId()).thenReturn(6L);
        when(discussions.findItems(ROW)).thenReturn(List.of(item));

        record(READ_AT, resolved(REVIEWER, RESOLVED_AT));

        assertThat(events)
                .containsExactly(new ReviewThreadChangedEvent(5L, 6L, DISCUSSION, true, String.valueOf(REVIEWER)));
        verify(items).refresh(mergeRequest.itemKind(), List.of(ROW));
    }

    @Test
    void shouldRecordNothingFromAReadThatIsNotNewer() {
        mergeRequest.setDiscussionsObservedAt(READ_AT);

        assertThat(record(READ_AT, resolved(REVIEWER, RESOLVED_AT))).isFalse();

        verifyNoInteractions(discussions);
        verify(notes, never()).findOrCreateUser(any(GitLabUserLookup.class), anyLong());
    }

    @Test
    void shouldRecordNothingOnAnotherMergeRequestAtTheNumber() {
        mergeRequest.setNativeId(NATIVE_ID - 1);

        assertThat(record(READ_AT, resolved(REVIEWER, RESOLVED_AT))).isFalse();

        assertThat(mergeRequest.getDiscussionsObservedAt()).isNull();
        verifyNoInteractions(discussions);
    }

    /** An erased person is linked to nothing again (#6188). */
    @Test
    void shouldNameNobodyWhenAnErasedPersonResolvedTheDiscussion() {
        record(READ_AT, resolved(ERASED, RESOLVED_AT));

        assertThat(saved().getResolved()).isTrue();
        assertThat(saved().getResolvedBy()).isNull();
        verify(notes, never()).findOrCreateUser(any(GitLabUserLookup.class), anyLong());
    }

    /** The stored person did not resolve it this time, so they do not stay as the one who did. */
    @Test
    void shouldNameNobodyForANewResolutionThatTheReadNamesNobodyFor() {
        Discussion stored = resolvedByAnother();
        Instant again = RESOLVED_AT.plusSeconds(3600);

        record(READ_AT, resolved(null, again));

        assertThat(stored.getResolvedBy()).isNull();
        assertThat(stored.getResolvedAt()).isEqualTo(again);
    }

    @Test
    void shouldKeepThePersonOfTheStoredResolutionWhenTheReadNamesNobody() {
        Discussion stored = resolvedByAnother();
        User another = Objects.requireNonNull(stored.getResolvedBy());

        record(READ_AT, resolved(null, RESOLVED_AT));

        assertThat(stored.getResolvedBy()).isSameAs(another);
        verifyNoInteractions(items);
    }

    @Test
    void shouldMakeNoDiscussionWhenErasedPeopleWroteEachComment() {
        assertThat(record(READ_AT, read(true, null, null, note(601, ERASED, position()))))
                .isTrue();

        verify(discussions, never()).save(any());
        assertThat(events).isEmpty();
    }

    /** A general discussion has no state that a review reads. */
    @Test
    void shouldRecordNoStateOfADiscussionOnNoLine() {
        record(READ_AT, read(true, null, null, note(601, REVIEWER, null)));

        verifyNoInteractions(discussions);
    }

    /** A discussion from before GitLab had its own tables has no id. Its note names it. */
    @Test
    void shouldGiveAStoredDiscussionItsIdWhenOneOfItsNotesNamesIt() {
        Discussion unnamed = Discussion.on(mergeRequest);
        unnamed.setResolved(false);
        var stored = new Note();
        stored.setDiscussion(unnamed);
        when(storedNotes.findByProviderIdAndNativeId(PROVIDER_ID, 601L)).thenReturn(Optional.of(stored));

        record(READ_AT, resolved(REVIEWER, RESOLVED_AT));

        assertThat(unnamed.getNativeId()).isEqualTo(DISCUSSION);
        assertThat(unnamed.getResolved()).isTrue();
        verify(discussions, never()).save(any());
    }

    private Discussion resolvedByAnother() {
        Discussion stored = Discussion.on(mergeRequest);
        stored.setNativeId(DISCUSSION);
        stored.setResolved(true);
        stored.setResolvedAt(RESOLVED_AT);
        stored.setResolvedBy(person(77L, 1L));
        when(discussions.find(ROW, DISCUSSION)).thenReturn(Optional.of(stored));
        return stored;
    }

    private boolean record(Instant requestedAt, ReadDiscussion read) {
        return writer.recordResolutions(project, 3, NATIVE_ID, requestedAt, List.of(read));
    }

    private Discussion saved() {
        var saved = ArgumentCaptor.forClass(Discussion.class);
        verify(discussions).save(saved.capture());
        return saved.getValue();
    }

    private void answers(Outcome first, Outcome... rest) {
        var answer = when(notes.storeRead(any(), any(), any(), anyBoolean(), any(), any()))
                .thenReturn(new GitLabNoteProcessor.Result(first, new Note()));
        for (Outcome outcome : rest) answer = answer.thenReturn(new GitLabNoteProcessor.Result(outcome, new Note()));
    }

    @SafeVarargs
    @SuppressWarnings("varargs") // it only reads the array
    private Stored store(Map<String, Object>... of) {
        return writer.store(read(false, null, null, of), ROW, SCOPE_ID, 1L, HEAD);
    }

    private List<NoteData> handedOver() {
        var data = ArgumentCaptor.forClass(NoteData.class);
        verify(notes, times(2)).storeRead(data.capture(), eq(mergeRequest), any(), anyBoolean(), any(), any());
        return data.getAllValues();
    }

    private List<Boolean> starts() {
        var starts = ArgumentCaptor.forClass(Boolean.class);
        verify(notes, times(2)).storeRead(any(), any(), any(), starts.capture(), any(), any());
        return starts.getAllValues();
    }

    private static ReadDiscussion resolved(@Nullable Long by, Instant at) {
        return read(true, by, at, note(601, REVIEWER, position()));
    }

    @SafeVarargs
    @SuppressWarnings("varargs") // it only reads the array
    private static ReadDiscussion read(
            boolean resolved, @Nullable Long by, @Nullable Instant at, Map<String, Object>... of) {
        var node = new HashMap<String, Object>(
                Map.of("id", DISCUSSION, "resolved", resolved, "notes", Map.of("nodes", List.of(of))));
        if (by != null) node.put("resolvedBy", user(by));
        if (at != null) node.put("resolvedAt", at.toString());
        return Objects.requireNonNull(ReadDiscussion.from(node));
    }

    private static Map<String, Object> note(long id, long author, @Nullable Map<String, Object> position) {
        var note = new HashMap<String, Object>(Map.of(
                "id",
                "gid://gitlab/Note/" + id,
                "body",
                "Please add a regression test.",
                "system",
                false,
                "internal",
                false,
                "createdAt",
                "2026-04-15T10:23:58.766+02:00",
                "updatedAt",
                "2026-04-15T10:23:58.766+02:00",
                "author",
                user(author)));
        if (position != null) note.put("position", position);
        return note;
    }

    private static Map<String, Object> user(long nativeId) {
        return Map.of("id", "gid://gitlab/User/" + nativeId, "username", "user" + nativeId);
    }

    private static Map<String, Object> position() {
        return Map.of(
                "filePath",
                "src/App.java",
                "newPath",
                "src/App.java",
                "oldPath",
                "src/App.java",
                "newLine",
                12,
                "diffRefs",
                Map.of("baseSha", "a".repeat(40), "headSha", HEAD, "startSha", "a".repeat(40)));
    }

    private static User person(long id, long nativeId) {
        var user = new User();
        user.setId(id);
        user.setNativeId(nativeId);
        return user;
    }
}
