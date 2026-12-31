package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWork;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.GitLabNoteProcessor.NoteData;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.GitLabNoteProcessor.Outcome;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.dto.GitLabNoteEventDTO.EmbeddedIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.dto.GitLabNoteEventDTO.EmbeddedMergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent.CommentAuthorCorrected;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent.ReviewCommentAuthorCorrected;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent.ReviewCommentCreated;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent.ReviewDeleted;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent.ReviewSubmitted;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** Who a note belongs to and where it stands. The envelope {@code user} of a note webhook is only who acted. */
@Tag("unit")
class GitLabNoteTest extends BaseUnitTest {
    private static final long PROVIDER_ID = 2L;
    private static final long PROJECT_ID = 1L;
    private static final long PROJECT_NATIVE_ID = 246_765L;
    private static final long SCOPE_ID = 3L;
    private static final long NOTE_ID = 4_406_174L;
    private static final long NOTE_ROW = 10L;
    private static final long DISCUSSION_ROW = 81L;
    private static final String DISCUSSION = "gid://gitlab/Discussion/7c831f95";
    private static final long AUTHOR = 90_001L;
    private static final long EDITOR = 90_002L;
    private static final long PARENT_AUTHOR = 90_003L;
    private static final NotePosition LINE = new NotePosition("src/a.ts", "src/a.ts", null, 12, "head", null);

    /** The three places where a note can stand. */
    private enum On {
        ISSUE,
        MERGE_REQUEST,
        CHANGES
    }

    private final GitLabUserService users = mock(GitLabUserService.class);
    private final UserRepository storedUsers = mock(UserRepository.class);
    private final NoteRepository notes = mock(NoteRepository.class);
    private final DiscussionRepository discussions = mock(DiscussionRepository.class);
    private final GitLabIssueRepository issues = mock(GitLabIssueRepository.class);
    private final MergeRequestRepository mergeRequests = mock(MergeRequestRepository.class);
    private final GitLabDeletedItems deletedItems = mock(GitLabDeletedItems.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final List<Object> events = new ArrayList<>();
    private final Project project = new Project();

    private GitLabNoteProcessor processor;
    private GitLabNoteParents parents;

    @BeforeEach
    void setUp() {
        processor = new GitLabNoteProcessor(users, storedUsers, notes, discussions, deletedItems, events::add);
        ReflectionTestUtils.setField(processor, "entityManager", entityManager);
        parents = new GitLabNoteParents(
                users,
                storedUsers,
                issues,
                mergeRequests,
                processor,
                new GitLabItemIdentity(new SimpleMeterRegistry()),
                deletedItems);
        project.setId(PROJECT_ID);
        project.setNativeId(PROJECT_NATIVE_ID);
        project.setProviderId(PROVIDER_ID);
        project.setPathWithNamespace("hephaestustest/demo-repository");
        when(notes.save(any(Note.class))).thenAnswer(call -> {
            Note note = call.getArgument(0);
            if (note.getId() == null) note.setId(NOTE_ROW);
            return note;
        });
        when(discussions.save(any(Discussion.class))).thenAnswer(call -> {
            Discussion discussion = call.getArgument(0);
            discussion.setId(DISCUSSION_ROW);
            return discussion;
        });
        when(issues.save(any(GitLabIssue.class))).thenAnswer(call -> {
            GitLabIssue issue = call.getArgument(0);
            issue.setId(100L);
            return issue;
        });
        when(mergeRequests.save(any(MergeRequest.class))).thenAnswer(call -> {
            MergeRequest mergeRequest = call.getArgument(0);
            mergeRequest.setId(101L);
            return mergeRequest;
        });
    }

    // Who wrote the note

    @ParameterizedTest
    @EnumSource
    void shouldAttributeTheNoteToItsAuthorWhenSomeoneElseEditsIt(On on) {
        storedParent(on);
        User author = person(200L, AUTHOR);
        when(storedUsers.findByNativeIdAndProviderId(AUTHOR, PROVIDER_ID)).thenReturn(Optional.of(author));

        assertThat(stored(deliver(on, EDITOR, AUTHOR)).getAuthor()).isSameAs(author);

        verify(users, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
    }

    /** The author that GitLab reports is stored when the editor acted and the author has no stored row (#6206). */
    @ParameterizedTest
    @EnumSource
    void shouldStoreTheAuthorThatGitLabReportsWhenSomeoneElseEditsANewNote(On on) {
        storedParent(on);
        User author = reported(200L, AUTHOR);

        assertThat(stored(deliver(on, EDITOR, AUTHOR)).getAuthor()).isSameAs(author);

        verify(storedUsers, never()).findByNativeIdAndProviderId(anyLong(), anyLong());
    }

    @ParameterizedTest
    @EnumSource
    void shouldKeepTheStoredAuthorWhenAnEditNamesNoAuthor(On on) {
        User author = person(200L, AUTHOR);
        storedNote(on, storedParent(on)).setAuthor(author);

        assertThat(stored(deliver(on, EDITOR, null)).getAuthor()).isSameAs(author);

        verify(users, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
        assertThat(corrections()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void shouldLeaveTheAuthorUnknownWhenANewNoteNamesNoAuthor(On on) {
        storedParent(on);

        assertThat(stored(deliver(on, EDITOR, null)).getAuthor()).isNull();

        verifyNoUserIsMade();
        assertThat(reviews()).isEmpty();
    }

    /** A note that an earlier release stored under its editor takes GitLab's author on the next webhook (#6206). */
    @ParameterizedTest
    @EnumSource
    void shouldCorrectAStoredEditorWhenAWebhookNamesTheAuthor(On on) {
        storedNote(on, storedParent(on)).setAuthor(person(201L, EDITOR));
        User author = reported(200L, AUTHOR);

        assertThat(stored(deliver(on, EDITOR, AUTHOR)).getAuthor()).isSameAs(author);

        assertThat(corrections()).containsExactly(200L);
        // The review was reported for the editor, so it goes. The next sync reports it for the author.
        assertThat(removedReviews()).hasSize(on == On.CHANGES ? 1 : 0);
        assertThat(reviews()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void shouldCorrectAStoredEditorWhenASyncNamesTheAuthor(On on) {
        GitLabWork parent = parent(on);
        storedNote(on, parent).setAuthor(person(201L, EDITOR));
        User author = person(200L, AUTHOR);
        when(users.findOrCreateUser(any(GitLabUserLookup.class), anyLong())).thenReturn(author);

        assertThat(stored(read(on, parent, true)).getAuthor()).isSameAs(author);

        assertThat(corrections()).containsExactly(200L);
    }

    // The words

    @ParameterizedTest
    @EnumSource
    void shouldStoreEmptyWordsWhenANewNoteCarriesNone(On on) {
        storedParent(on);

        assertThat(stored(deliver(on, AUTHOR, AUTHOR, null, null)).getBody()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void shouldKeepTheStoredWordsWhenAnEditCarriesNone(On on) {
        storedNote(on, storedParent(on));

        assertThat(stored(deliver(on, EDITOR, null, null, null)).getBody()).isEqualTo("Original words");
    }

    /** Hephaestus finds its own reply by a mark in the words, so the mark must survive. */
    @ParameterizedTest
    @EnumSource
    void shouldKeepTheMarkOfAReply(On on) {
        String words = "Already running.\n"
                + DeliveryKeys.replyMarker(DeliveryKeys.key(DeliveryKeys.Kind.REPLY, SCOPE_ID, "fixture"));
        storedParent(on);

        assertThat(stored(deliver(on, AUTHOR, AUTHOR, null, words)).getBody()).isEqualTo(words);
    }

    /** A webhook or a page that waited must not bring older words back. */
    @Test
    void shouldKeepTheStoredWordsWhenAnOlderEditArrivesLate() {
        storedNote(On.ISSUE, storedParent(On.ISSUE)).setUpdatedAt(Instant.parse("2026-02-02T00:00:00Z"));

        assertThat(stored(deliver(On.ISSUE, EDITOR, AUTHOR)).getBody()).isEqualTo("Original words");

        verify(notes, never()).save(any());
        assertThat(events).isEmpty();
    }

    /** The time of the last change is GitLab's own: an edit without new words still moves it, a missing one does not. */
    @ParameterizedTest
    @CsvSource({"2026-02-01T09:00:00Z, false", "2026-02-03T00:00:00Z, true", ", false"})
    void shouldFollowTheTimeOfTheLastChangeWhenASyncReadsANoteAgain(@Nullable Instant updatedAt, boolean changes) {
        Instant before = Instant.parse("2026-02-01T09:00:00Z");
        GitLabWork parent = storedParent(On.ISSUE);
        Note note = storedNote(On.ISSUE, parent);
        note.setUpdatedAt(before);

        processor.storeRead(
                new NoteData(NOTE_ID, "Original words", null, null, null, updatedAt, null, null, null),
                parent,
                null,
                false,
                ProcessingContext.forSync(SCOPE_ID, project).event(),
                CommentRead.UNCONFIRMED);

        assertThat(note.getUpdatedAt()).isEqualTo(changes ? updatedAt : before);
        if (changes)
            assertThat(events)
                    .singleElement()
                    .isInstanceOfSatisfying(
                            ScmDomainEvent.CommentUpdated.class,
                            event -> assertThat(event.changedFields()).containsExactly("updatedAt"));
        else assertThat(events).isEmpty();
    }

    /** A note that was edited before the first sync is new, not updated. */
    @Test
    void shouldReportOnlyANewNoteWhenItWasEditedBeforeTheFirstRead() {
        Note note = stored(read(On.ISSUE, storedParent(On.ISSUE), false));

        assertThat(note.getUpdatedAt()).isAfter(note.getCreatedAt());
        assertThat(events).singleElement().isInstanceOf(ScmDomainEvent.CommentCreated.class);
    }

    // The issue or merge request that the note creates

    @ParameterizedTest
    @EnumSource
    void shouldStoreTheParentWithItsOwnAuthorWhenItsNoteArrivesFirst(On on) {
        User commenter = person(200L, AUTHOR);
        when(users.findOrCreateUser(any(GitLabWebhookUser.class), anyLong())).thenReturn(commenter);
        User parentAuthor = person(300L, PARENT_AUTHOR);
        when(storedUsers.findByNativeIdAndProviderId(PARENT_AUTHOR, PROVIDER_ID))
                .thenReturn(Optional.of(parentAuthor));

        Note note = stored(deliver(on, AUTHOR, AUTHOR, PARENT_AUTHOR, "Words"));

        assertThat(note.getAuthor()).isSameAs(commenter);
        assertThat(note.getWork().getAuthor()).isSameAs(parentAuthor);
        assertThat(description(note.getWork())).isEqualTo("What the parent says");
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreNobodyAsTheAuthorOfTheParentWhenThePayloadNamesNone(On on) {
        assertThat(stored(deliver(on, AUTHOR, AUTHOR)).getWork().getAuthor()).isNull();
    }

    // Another issue or merge request

    @Test
    void shouldRefuseANoteForAnotherMergeRequestAtTheSameNumber() {
        when(mergeRequests.lock(PROJECT_ID, 2)).thenReturn(Optional.of(mergeRequest(101L, 334_048L)));

        assertThat(deliver(On.CHANGES, AUTHOR, AUTHOR)).isNull();

        verify(notes, never()).save(any());
        verifyNoInteractions(discussions);
        assertThat(events).isEmpty();
    }

    /** Note ids are unique in the instance, so a webhook can name the note of other work. It changes nothing there. */
    @ParameterizedTest
    @EnumSource
    void shouldNotTouchTheNoteOfAnotherParentWhenAWebhookNamesIt(On on) {
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(true);
        storedParent(on);
        storedNote(on, another(on));

        assertThat(deliver(on, EDITOR, AUTHOR)).isNull();

        assertUntouched();
    }

    @ParameterizedTest
    @EnumSource
    void shouldNotTouchTheNoteOfAnotherParentWhenASyncNamesIt(On on) {
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(true);
        storedNote(on, another(on));

        assertThat(read(on, parent(on), true).outcome()).isEqualTo(Outcome.REFUSED);

        assertUntouched();
    }

    // An erased person

    /** An erased person's new note is stored nowhere, and neither is its parent (#6188). */
    @ParameterizedTest
    @EnumSource
    void shouldWriteNothingForANoteOfAnErasedAuthor(On on) {
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(true);

        assertThat(deliver(on, EDITOR, AUTHOR, PARENT_AUTHOR, "Words")).isNull();

        verify(issues, never()).save(any());
        verify(mergeRequests, never()).save(any());
        verifyNoInteractions(storedUsers, discussions);
        assertUntouched();
    }

    /**
     * A note that an earlier release stored under its editor loses its words and author when GitLab names an erased
     * author, as their erasure could not find it, and the editor keeps no credit for it (#6206). The row is locked
     * first and read again after the write.
     */
    @ParameterizedTest
    @EnumSource
    void shouldWithholdAStoredNoteWhenAWebhookNamesAnErasedAuthor(On on) {
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(true);
        Note stored = storedNote(on, storedParent(on));
        when(notes.withhold(NOTE_ROW)).thenReturn(1);

        assertThat(Objects.requireNonNull(deliver(on, EDITOR, AUTHOR)).outcome())
                .isEqualTo(Outcome.WITHHELD);

        assertWithheld(on, stored);
    }

    @ParameterizedTest
    @EnumSource
    void shouldWithholdAStoredNoteWhenASyncNamesAnErasedAuthor(On on) {
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(true);
        GitLabWork parent = parent(on);
        Note stored = storedNote(on, parent);
        when(notes.withhold(NOTE_ROW)).thenReturn(1);

        // The row stays the start of its discussion, so the caller gets it.
        assertThat(read(on, parent, true)).isEqualTo(new GitLabNoteProcessor.Result(Outcome.WITHHELD, stored));

        assertWithheld(on, stored);
    }

    /** A note that is withheld already changes nothing and publishes nothing again. */
    @ParameterizedTest
    @EnumSource
    void shouldPublishNothingForANoteThatIsWithheldAlready(On on) {
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(true);
        storedNote(on, storedParent(on));
        when(notes.withhold(NOTE_ROW)).thenReturn(0);

        deliver(on, EDITOR, AUTHOR);

        verify(notes).withhold(NOTE_ROW);
        verifyNoInteractions(entityManager);
        assertThat(events).isEmpty();
    }

    /** An erasure that commits after the first check still stops the write: the check comes again under the lock. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWriteNothingWhenTheAuthorIsErasedBeforeTheSave(boolean stored) {
        GitLabWork parent = storedParent(On.CHANGES);
        if (stored) storedNote(On.CHANGES, parent);
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(false, true);

        assertThat(Objects.requireNonNull(deliver(On.CHANGES, EDITOR, AUTHOR)).outcome())
                .isEqualTo(Outcome.WITHHELD);

        var order = inOrder(notes, users);
        order.verify(users).erased(PROVIDER_ID, AUTHOR);
        order.verify(notes).lock(PROVIDER_ID, NOTE_ID);
        order.verify(users).erased(PROVIDER_ID, AUTHOR);
        verify(notes, never()).save(any());
        verify(discussions, never()).save(any());
        assertThat(events).isEmpty();
    }

    /** The database marks a row that the erasure blanked. GitLab still gives the words, and no write brings them back. */
    @Test
    void shouldNotFillAnErasedNoteAgain() {
        ReflectionTestUtils.setField(storedNote(On.ISSUE, storedParent(On.ISSUE)), "authoredTextErased", true);

        assertThat(Objects.requireNonNull(deliver(On.ISSUE, EDITOR, AUTHOR)).outcome())
                .isEqualTo(Outcome.WITHHELD);

        assertUntouched();
    }

    /** The skip names its reason only: no note, user or provider ID (#6206). It is DEBUG, as each sync reads it again. */
    @Test
    void shouldLogTheSkipWithItsReasonOnly() {
        when(users.erased(PROVIDER_ID, AUTHOR)).thenReturn(true);
        try (var logs = new LogCapture(BaseGitLabProcessor.class, Level.DEBUG)) {
            deliver(On.ISSUE, EDITOR, AUTHOR);

            assertThat(logs.messagesAtLeast(Level.DEBUG)).containsExactly("Skipped note: reason=erasedAuthor");
            assertThat(logs.messagesAtLeast(Level.INFO)).isEmpty();
        }
    }

    // A place on the changes

    @Test
    void shouldStoreThePlaceOfTheNoteAndItsDiscussion() {
        storedParent(On.CHANGES);

        Note note = stored(deliver(On.CHANGES, AUTHOR, AUTHOR));

        assertThat(note.getPath()).isEqualTo("src/a.ts");
        assertThat(note.getLine()).isEqualTo(12);
        assertThat(note.getOldLine()).isNull();
        assertThat(note.getCommitSha()).isEqualTo("head");
        Discussion discussion = Objects.requireNonNull(note.getDiscussion());
        assertThat(discussion.getNativeId()).isEqualTo(DISCUSSION);
        assertThat(discussion.getResolved()).isFalse();
        assertThat(events).hasExactlyElementsOfTypes(ReviewCommentCreated.class);
    }

    @Test
    void shouldKeepTheOldLineWhenTheNoteStandsOnARemovedLine() {
        var removed = new NotePosition("src/a.ts", "src/a.ts", 17, null, "head", null);

        Note note = stored(processor.storeDelivered(
                data("Words", AUTHOR, removed),
                parent(On.CHANGES),
                null,
                ProcessingContext.forWebhook(1L, project, "")));

        assertThat(note.getLine()).isEqualTo(17);
        assertThat(note.getNewLine()).isNull();
    }

    /** GitLab moves the place with later pushes. The reader wrote about the place that is stored. */
    @Test
    void shouldKeepTheFirstPlaceWhenALaterReadNamesAnother() {
        GitLabWork parent = parent(On.CHANGES);
        storedNote(On.CHANGES, parent);
        var moved = new NotePosition("src/b.ts", "src/b.ts", null, 99, "later", null);

        Note note = stored(processor.storeDelivered(
                data("Words", null, moved), parent, null, ProcessingContext.forWebhook(1L, project, "")));

        assertThat(note.getPath()).isEqualTo("src/a.ts");
        assertThat(note.getLine()).isEqualTo(12);
        assertThat(note.getCommitSha()).isEqualTo("head");
    }

    // A reviewer who only comments

    @Test
    void shouldReportAReviewWhenAnotherPersonStartsADiscussionOnALine() {
        storedMergeRequestOf(person(300L, PARENT_AUTHOR));
        reported(200L, AUTHOR);

        deliver(On.CHANGES, EDITOR, AUTHOR);

        assertThat(reviews()).singleElement().satisfies(event -> {
            assertThat(event.review().id()).isEqualTo(DISCUSSION_ROW);
            assertThat(event.review().authorId()).isEqualTo(200L);
            assertThat(event.review().pullRequestId()).isEqualTo(101L);
            assertThat(event.repeated()).isFalse();
        });
    }

    @Test
    void shouldReportNoReviewWhenTheAuthorOfTheMergeRequestCommentsOnALine() {
        storedMergeRequestOf(person(200L, AUTHOR));
        reported(200L, AUTHOR);

        deliver(On.CHANGES, EDITOR, AUTHOR);

        assertThat(events).hasExactlyElementsOfTypes(ReviewCommentCreated.class);
    }

    @Test
    void shouldReportNoReviewWhenAnotherPersonCommentsOnNoLine() {
        storedMergeRequestOf(person(300L, PARENT_AUTHOR));
        reported(200L, AUTHOR);

        deliver(On.MERGE_REQUEST, EDITOR, AUTHOR);

        assertThat(reviews()).isEmpty();
    }

    @Test
    void shouldReportNoReviewWhenTheNoteAnswersAnEarlierOne() {
        storedParent(On.CHANGES);
        reported(200L, AUTHOR);
        when(notes.findFirstByDiscussion_IdOrderByCreatedAtAscNativeIdAsc(DISCUSSION_ROW))
                .thenReturn(Optional.of(note(NOTE_ID - 1)));

        deliver(On.CHANGES, EDITOR, AUTHOR);

        assertThat(reviews()).isEmpty();
    }

    /** Only the webhook of a new note proves which head was reviewed, so a later report starts no practice review. */
    @Test
    void shouldReportTheReviewAsRepeatedWhenASyncReadsIt() {
        when(users.findOrCreateUser(any(GitLabUserLookup.class), anyLong())).thenReturn(person(200L, AUTHOR));

        read(On.CHANGES, parent(On.CHANGES), true);

        assertThat(reviews())
                .singleElement()
                .extracting(ReviewSubmitted::repeated)
                .isEqualTo(true);
    }

    /** The answer goes into the discussion of the command. Without one there is no place for it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskForTheReviewWithTheDiscussionAsTheReplyAddressWhenASyncFindsACommand(boolean inDiscussion) {
        var mergeRequest = mergeRequest(101L, 334_047L);
        mergeRequest.setHeadSha("head");
        when(users.findOrCreateUser(any(GitLabUserLookup.class), anyLong())).thenReturn(person(200L, AUTHOR));
        Instant at = Instant.parse("2026-01-31T18:03:37Z");

        processor.storeRead(
                new NoteData(
                        NOTE_ID,
                        "/hephaestus review",
                        "https://gitlab.lrz.de/note",
                        AUTHOR,
                        at,
                        at,
                        inDiscussion ? DISCUSSION : null,
                        null,
                        null),
                mergeRequest,
                new GitLabUserLookup("gid://gitlab/User/" + AUTHOR, "author", "Author", null, null, null, false),
                true,
                ProcessingContext.forSync(SCOPE_ID, project).event(),
                new CommentRead("head", true, 8L));

        assertThat(events)
                .filteredOn(SyncedReviewCommand.class::isInstance)
                .containsExactly(new SyncedReviewCommand(
                        IntegrationKind.GITLAB,
                        SCOPE_ID,
                        8L,
                        101L,
                        PROVIDER_ID,
                        AUTHOR,
                        NOTE_ID,
                        PROJECT_NATIVE_ID,
                        inDiscussion ? "gid://gitlab/MergeRequest/334047 " + DISCUSSION : null,
                        at));
    }

    private static @Nullable String description(GitLabWork work) {
        return work instanceof MergeRequest mergeRequest
                ? mergeRequest.getDescription()
                : ((GitLabIssue) work).getDescription();
    }

    private GitLabNoteProcessor.@Nullable Result deliver(On on, long actor, @Nullable Long author) {
        return deliver(on, actor, author, null, "Edited words");
    }

    /** As the handler does it: the parent first, then the note. */
    private GitLabNoteProcessor.@Nullable Result deliver(
            On on, long actor, @Nullable Long author, @Nullable Long parentAuthor, @Nullable String body) {
        var context = ProcessingContext.forWebhook(SCOPE_ID, project, "update");
        var by = new GitLabWebhookUser(actor, "actor" + actor, "Actor", null, null);
        GitLabWork parent = parents.resolve(event(on, by, author, parentAuthor, body), context);
        if (parent == null) return null;
        var position = on == On.CHANGES ? LINE : null;
        return processor.storeDelivered(data(body, author, position), parent, by, context);
    }

    private GitLabNoteProcessor.Result read(On on, GitLabWork parent, boolean starts) {
        return processor.storeRead(
                data("Read words", AUTHOR, on == On.CHANGES ? LINE : null, null),
                parent,
                new GitLabUserLookup("gid://gitlab/User/" + AUTHOR, "author", "Author", null, null, null, false),
                starts,
                ProcessingContext.forSync(SCOPE_ID, project).event(),
                CommentRead.UNCONFIRMED);
    }

    private static NoteData data(@Nullable String body, @Nullable Long author, @Nullable NotePosition position) {
        return data(body, author, position, position == null ? null : position.headSha());
    }

    private static NoteData data(
            @Nullable String body,
            @Nullable Long author,
            @Nullable NotePosition position,
            @Nullable String reviewedCommit) {
        return new NoteData(
                NOTE_ID,
                body,
                "https://gitlab.lrz.de/note",
                author,
                Instant.parse("2026-01-31T18:03:37Z"),
                Instant.parse("2026-02-01T09:00:00Z"),
                position == null ? null : DISCUSSION,
                position,
                reviewedCommit);
    }

    private static Note stored(GitLabNoteProcessor.@Nullable Result result) {
        assertThat(result).isNotNull();
        assertThat(result.outcome()).isEqualTo(Outcome.STORED);
        return Objects.requireNonNull(result.note());
    }

    private GitLabWork storedParent(On on) {
        GitLabWork parent = parent(on);
        if (parent instanceof MergeRequest mergeRequest)
            when(mergeRequests.lock(PROJECT_ID, 2)).thenReturn(Optional.of(mergeRequest));
        else when(issues.lock(PROJECT_ID, 5)).thenReturn(Optional.of((GitLabIssue) parent));
        return parent;
    }

    private GitLabWork parent(On on) {
        return on == On.ISSUE ? issue(100L, 422_296L) : mergeRequest(101L, 334_047L);
    }

    private GitLabWork another(On on) {
        return on == On.ISSUE ? issue(999L, 999L) : mergeRequest(999L, 999L);
    }

    private GitLabIssue issue(long id, long nativeId) {
        var issue = new GitLabIssue();
        issue.setId(id);
        issue.setNativeId(nativeId);
        issue.setIid(5);
        issue.setProviderId(PROVIDER_ID);
        issue.setProject(project);
        return issue;
    }

    private MergeRequest mergeRequest(long id, long nativeId) {
        var mergeRequest = new MergeRequest();
        mergeRequest.setId(id);
        mergeRequest.setNativeId(nativeId);
        mergeRequest.setIid(2);
        mergeRequest.setProviderId(PROVIDER_ID);
        mergeRequest.setProject(project);
        return mergeRequest;
    }

    private void storedMergeRequestOf(User author) {
        ((MergeRequest) storedParent(On.CHANGES)).setAuthor(author);
    }

    private Note storedNote(On on, GitLabWork parent) {
        Note note = note(NOTE_ID);
        note.setWork(parent);
        note.setBody("Original words");
        if (on == On.CHANGES) {
            note.setNewPath("src/a.ts");
            note.setNewLine(12);
            note.setCommitSha("head");
            var discussion = Discussion.on(parent);
            discussion.setId(DISCUSSION_ROW);
            discussion.setNativeId(DISCUSSION);
            note.setDiscussion(discussion);
        }
        when(notes.findByProviderIdAndNativeId(PROVIDER_ID, NOTE_ID)).thenReturn(Optional.of(note));
        when(notes.lock(PROVIDER_ID, NOTE_ID)).thenReturn(Optional.of(note));
        startsItsDiscussion(note);
        return note;
    }

    private static Note note(long nativeId) {
        var note = new Note();
        note.setId(nativeId == NOTE_ID ? NOTE_ROW : 9L);
        note.setNativeId(nativeId);
        note.setProviderId(PROVIDER_ID);
        return note;
    }

    private void startsItsDiscussion(Note note) {
        when(notes.findFirstByDiscussion_IdOrderByCreatedAtAscNativeIdAsc(DISCUSSION_ROW))
                .thenReturn(Optional.of(note));
    }

    /** The person whom GitLab reports for the id. Their new note is the first of its discussion. */
    private User reported(long id, long nativeId) {
        User user = person(id, nativeId);
        when(users.findOrCreateReportedUser(nativeId, PROVIDER_ID)).thenReturn(user);
        startsItsDiscussion(note(NOTE_ID));
        return user;
    }

    private static User person(long id, long nativeId) {
        var user = new User();
        user.setId(id);
        user.setNativeId(nativeId);
        user.setType(User.Type.USER);
        return user;
    }

    private void verifyNoUserIsMade() {
        verify(users, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
        verify(users, never()).findOrCreateReportedUser(anyLong(), anyLong());
    }

    private void assertUntouched() {
        verify(notes, never()).withhold(anyLong());
        verify(notes, never()).save(any());
        verifyNoInteractions(entityManager);
        assertThat(events).isEmpty();
    }

    private void assertWithheld(On on, Note stored) {
        var order = inOrder(notes, users, entityManager);
        order.verify(notes).lock(PROVIDER_ID, NOTE_ID);
        order.verify(users).erased(PROVIDER_ID, AUTHOR);
        order.verify(notes).withhold(NOTE_ROW);
        order.verify(entityManager).refresh(stored);
        verify(notes, never()).save(any());
        assertThat(corrections()).containsExactly((Long) null);
        assertThat(removedReviews()).hasSize(on == On.CHANGES ? 1 : 0);
        assertThat(events).hasSize(on == On.CHANGES ? 2 : 1);
    }

    /** The person whom each correction of an author names, or null for nobody. */
    private List<@Nullable Long> corrections() {
        var people = new ArrayList<@Nullable Long>();
        for (Object event : events) {
            if (event instanceof CommentAuthorCorrected corrected) people.add(corrected.authorId());
            if (event instanceof ReviewCommentAuthorCorrected corrected) people.add(corrected.authorId());
        }
        return people;
    }

    private List<ReviewSubmitted> reviews() {
        return events.stream()
                .filter(ReviewSubmitted.class::isInstance)
                .map(ReviewSubmitted.class::cast)
                .toList();
    }

    private List<ReviewDeleted> removedReviews() {
        return events.stream()
                .filter(ReviewDeleted.class::isInstance)
                .map(ReviewDeleted.class::cast)
                .toList();
    }

    private static GitLabNoteEventDTO event(
            On on, GitLabWebhookUser actor, @Nullable Long author, @Nullable Long parentAuthor, @Nullable String body) {
        String created = "2026-01-31 19:03:37 +0100";
        var note = new NoteAttributes(
                NOTE_ID,
                body,
                on == On.ISSUE ? "Issue" : "MergeRequest",
                false,
                false,
                null,
                null,
                "update",
                "https://gitlab.lrz.de/note",
                created,
                "2026-02-01 10:00:00 +0100",
                "7c831f95",
                null,
                author,
                on == On.ISSUE ? 422_296L : 334_047L,
                PROJECT_NATIVE_ID);
        var webhookProject = new GitLabWebhookProject(
                PROJECT_NATIVE_ID,
                "demo-repository",
                "https://gitlab.lrz.de/hephaestustest/demo-repository",
                "hephaestustest/demo-repository");
        if (on == On.ISSUE) {
            var issue = new EmbeddedIssue(
                    422_296L,
                    5,
                    "Add user authentication",
                    "What the parent says",
                    "opened",
                    false,
                    "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5",
                    created,
                    created,
                    parentAuthor,
                    PROJECT_NATIVE_ID);
            return new GitLabNoteEventDTO("note", "note", actor, webhookProject, note, issue, null);
        }
        var mergeRequest = new EmbeddedMergeRequest(
                334_047L,
                2,
                "Implement OAuth authentication",
                "What the parent says",
                "opened",
                false,
                "feature/oauth",
                "main",
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2",
                created,
                created,
                null,
                parentAuthor,
                PROJECT_NATIVE_ID,
                null);
        return new GitLabNoteEventDTO("note", "note", actor, webhookProject, note, null, mergeRequest);
    }
}
