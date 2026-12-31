package de.tum.cit.aet.hephaestus.work.scm.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup.CommentIds;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Change;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangeContent;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ClosingIssue;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.CodeThread;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Review;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ThreadComment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What Hephaestus says before merge advice, from what a tool answers about a change and its discussion. */
class MergeReadinessContentSourceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long DEVELOPER = 2L;
    private static final long CHANGE = 50L;
    private static final long PROJECT = 42L;
    private static final String HEAD = "a".repeat(40);
    private static final String NOTE = "<!-- hephaestus-diff-note --> A practice note.";
    private static final Instant TEN = Instant.parse("2026-10-14T10:00:00Z");
    private static final Person STUDENT = new Person(11L, "student", false);
    private static final Person TUTOR = new Person(12L, "tutor", false);
    private static final Person BOT = new Person(13L, "ci-bot", true);

    @Mock
    private ScmConversationWorkQuery work;

    @Mock
    private ToolOwnWork tool;

    @Mock
    private DeliveredPullRequestCommentLookup delivered;

    private final ObjectMapper json = new ObjectMapper();
    private final List<Review> reviews = new ArrayList<>();
    /** Newest first, as each tool gives them. */
    private final List<Comment> notes = new ArrayList<>();

    private final List<ThreadComment> threads = new ArrayList<>();
    private final Set<Long> posted = new HashSet<>();
    private MergeReadinessContentSource source;
    private long nativeIds = 9_000L;

    @BeforeEach
    void answerFromTheLists() {
        lenient().when(tool.tools()).thenReturn(Set.of(IntegrationKind.GITLAB));
        lenient().when(work.actors(WORKSPACE, DEVELOPER)).thenReturn(List.of(reader(Feature.ALL)));
        lenient()
                .when(tool.content(anyLong(), any(), anyLong(), anyInt(), anyInt()))
                .thenReturn(new ChangeContent(List.of(), List.of(), List.of(), null, List.of(), 0, 0, List.of()));
        lenient()
                .when(tool.latestReviews(any(), anyLong(), anyInt()))
                .thenAnswer(call -> page(reviews, 0, call.getArgument(2)));
        lenient()
                .when(tool.comments(anyLong(), anyInt(), anyInt()))
                .thenAnswer(call -> page(notes, call.getArgument(1), call.getArgument(2)));
        lenient()
                .when(tool.threadComments(any(), anyLong(), anyInt(), anyInt()))
                .thenAnswer(call -> page(threads, call.getArgument(2), call.getArgument(3)));
        lenient()
                .when(delivered.findForPullRequest(anyLong(), anyLong(), any()))
                .thenAnswer(call -> new CommentIds(posted, posted, Set.of()));
        source = new MergeReadinessContentSource(
                work, new OwnWork(List.of(tool)), json, new IntegrationManifestRegistry(List.of()), delivered);
    }

    @Test
    void shouldKeepTheTutorsConditionBesideAnEmptyApprovalWhenTheChecksFailed() {
        reviews.add(review(TUTOR, "APPROVED", ""));
        note(TUTOR, "Please merge only once the checks are green.");
        note(TUTOR, "Reminder: green checks are required.");

        JsonNode entry = inspect(change(false, "UNSTABLE", ReviewDecision.APPROVED, CheckState.FAILURE, HEAD));

        assertThat(entry.path("mergeable").asString()).isEqualTo("NO");
        assertThat(entry.path("mergeStateStatus").asString()).isEqualTo("UNSTABLE");
        assertThat(entry.path("reviewDecision").asString()).isEqualTo("approved");
        assertThat(entry.path("checks").asString()).isEqualTo("FAILURE");
        assertThat(entry.path("checksFor").asString()).isEqualTo("CURRENT_HEAD");
        JsonNode approval = entry.path("latestReviews").get(0);
        assertThat(approval.path("reviewer").asString()).isEqualTo("tutor");
        assertThat(approval.has("body")).isFalse();
        assertThat(texts(entry.path("generalNotes")))
                .containsExactly(
                        "Please merge only once the checks are green.", "Reminder: green checks are required.");
        assertThat(entry.path("generalNotesStatus").asString()).isEqualTo("COMPLETE");
    }

    @Test
    void shouldGiveTheApprovalStateInWordsTheDeveloperReadsWhenNobodyApprovedOrSomeoneAskedForChanges() {
        assertThat(decision(ReviewDecision.REVIEW_REQUIRED)).isEqualTo("not approved yet");
        assertThat(decision(ReviewDecision.CHANGES_REQUESTED)).isEqualTo("changes requested");
        assertThat(decision(null)).isEqualTo("UNKNOWN");
    }

    /** A full page of approvals of erased people leaves a live one unread, so the list claims no missing approval. */
    @Test
    void shouldCallTheReviewsCutWhenErasedApprovalsFillThePageAheadOfALiveOne() {
        for (int i = 0; i < 30; i++) reviews.add(review(null, "APPROVED", ""));
        reviews.add(review(TUTOR, "APPROVED", ""));

        JsonNode entry = inspect(green());

        assertThat(entry.path("latestReviewsStatus").asString()).isEqualTo("TRUNCATED");
        assertThat(entry.path("latestReviews")).isEmpty();
    }

    /** An open thread still waits for a resolution after its comment lost its words. */
    @Test
    void shouldLeaveOutTheWordsOfAnErasedPersonAndKeepTheirOpenThread() {
        note(null, null);
        note(TUTOR, "Please merge after the review.");
        var answered = thread("UNRESOLVED");
        reply(answered, null, null);
        reply(answered, STUDENT, "I will rename it.");
        reply(thread("UNRESOLVED"), null, null);

        JsonNode entry = inspect(green());

        assertThat(texts(entry.path("generalNotes"))).containsExactly("Please merge after the review.");
        assertThat(entry.path("generalNotesStatus").asString()).isEqualTo("COMPLETE");
        assertThat(entry.path("threads").valueStream().map(open -> texts(open.path("comments"))))
                .containsExactly(List.of("I will rename it."), List.of());
        assertThat(entry.path("threadsStatus").asString()).isEqualTo("COMPLETE");
    }

    @Test
    void shouldKeepAConditionInAThreadHephaestusStartedAndLeaveOutAThreadThatIsOnlyItsOwn() {
        var answered = thread("UNRESOLVED");
        posted.add(reply(answered, TUTOR, NOTE));
        reply(answered, TUTOR, "Agreed, and please set up the checks before merging.");
        posted.add(reply(thread("UNRESOLVED"), TUTOR, NOTE));
        reply(thread("RESOLVED"), TUTOR, "Merge only after the checks run.");

        JsonNode entry = inspect(green());

        assertThat(entry.path("threads")).hasSize(2);
        JsonNode open = entry.path("threads").get(0);
        assertThat(open.path("state").asString()).isEqualTo("UNRESOLVED");
        assertThat(open.path("repliesToHephaestusNote").asBoolean()).isTrue();
        assertThat(texts(open.path("comments")))
                .containsExactly("Agreed, and please set up the checks before merging.");
        assertThat(entry.path("threads").get(1).path("resolvedBy").asString()).isEqualTo("student");
        assertThat(entry.path("threadsStatus").asString()).isEqualTo("COMPLETE");
    }

    @Test
    void shouldKeepANoteThatQuotesHephaestusAndLeaveOutTheOneItPosted() {
        posted.add(note(TUTOR, NOTE));
        note(TUTOR, "> " + NOTE + "\n\nSet up the checks before merging.");

        JsonNode quoted = inspect(green()).path("generalNotes");

        assertThat(quoted).hasSize(1);
        assertThat(quoted.get(0).path("body").asString()).endsWith("Set up the checks before merging.");
        assertThat(quoted.get(0).path("quotesHephaestusMarker").asBoolean()).isTrue();
    }

    @Test
    void shouldTellTheDevelopersOwnRepliesFromOtherParticipantsAndABotFromAPerson() {
        reviews.add(review(BOT, "APPROVED", ""));
        note(TUTOR, "Please say which issue this closes.");
        note(STUDENT, "Added the issue to the description.");
        note(BOT, "Pipeline passed.");

        JsonNode entry = inspect(green());

        assertThat(entry.path("latestReviews").get(0).path("bot").asBoolean()).isTrue();
        assertThat(entry.path("generalNotes")
                        .valueStream()
                        .map(note -> note.path("author").asString() + " "
                                + note.path("authorRelation").asString() + " bot="
                                + note.path("bot").asBoolean()))
                .containsExactly(
                        "tutor OTHER_PARTICIPANT bot=false",
                        "student WORK_AUTHOR bot=false",
                        "ci-bot OTHER_PARTICIPANT bot=true");
    }

    @Test
    void shouldFindAConditionBehindAPageOfHephaestusNotesAndCallTheNotesCutWhenTheyOutlastTheScan() {
        note(TUTOR, "Set up the checks before merging.");
        for (int i = 0; i < 60; i++) posted.add(note(TUTOR, NOTE));
        JsonNode found = inspect(green());
        assertThat(texts(found.path("generalNotes"))).containsExactly("Set up the checks before merging.");
        assertThat(found.path("generalNotesStatus").asString()).isEqualTo("COMPLETE");

        for (int i = 0; i < 150; i++) posted.add(note(TUTOR, NOTE));
        JsonNode cut = inspect(green());
        assertThat(cut.path("generalNotes")).isEmpty();
        assertThat(cut.path("generalNotesStatus").asString()).isEqualTo("TRUNCATED");
    }

    @Test
    void shouldSayWhatWasCutWhenAChangeHasMoreThanOneListTakes() {
        for (int i = 0; i < 11; i++) note(TUTOR, "note " + i);
        note(TUTOR, "x".repeat(5_000));
        for (int i = 0; i < 7; i++)
            reviews.add(review(new Person(100L + i, "reviewer-" + i, false), "COMMENTED", "y".repeat(5_000)));
        for (int i = 0; i < 6; i++) reply(thread("UNRESOLVED"), TUTOR, "open thread " + i);

        JsonNode entry = inspect(green());

        assertThat(entry.path("generalNotes")).hasSize(10);
        assertThat(entry.path("generalNotes").get(9).path("body").asString()).hasSize(1_000);
        assertThat(entry.path("generalNotes").get(9).path("bodyTruncated").asBoolean())
                .isTrue();
        assertThat(entry.path("latestReviews")).hasSize(5);
        assertThat(entry.path("threads")).hasSize(5);
        for (String list : List.of("generalNotes", "latestReviews", "threads"))
            assertThat(entry.path(list + "Status").asString()).as(list).isEqualTo("TRUNCATED");
    }

    @Test
    void shouldCallTheNotesCutWhenAConditionLiesPastTheCutOfItsText() {
        note(TUTOR, "z".repeat(1_000) + " Do not merge until the checks run.");

        JsonNode entry = inspect(green());

        assertThat(entry.path("generalNotesStatus").asString()).isEqualTo("TRUNCATED");
        assertThat(texts(entry.path("generalNotes")).getFirst()).doesNotContain("Do not merge");
    }

    @Test
    void shouldCallEachListCutWhenTheToolDidNotReadTheDiscussionWhole() {
        JsonNode entry = inspect(change(true, "CLEAN", null, CheckState.SUCCESS, HEAD, false));

        for (String list : List.of("generalNotes", "latestReviews", "threads"))
            assertThat(entry.path(list + "Status").asString()).as(list).isEqualTo("TRUNCATED");
    }

    @Test
    void shouldReportADismissedApprovalAsDismissed() {
        reviews.add(new Review(TUTOR, "APPROVED", true, TEN, null, null, null));
        reviews.add(review(TUTOR, "COMMENTED", "Almost there."));

        JsonNode latest = inspect(green()).path("latestReviews");

        assertThat(latest).hasSize(1);
        assertThat(latest.get(0).path("state").asString()).isEqualTo("DISMISSED");
        assertThat(latest.get(0).path("dismissedState").asString()).isEqualTo("APPROVED");
    }

    @Test
    void shouldClaimNoCheckResultWhenItBelongsToAnotherCommit() {
        assertThat(observed(CheckState.NO_PIPELINE, HEAD)).isEqualTo("NO_PIPELINE_REPORTED");
        assertThat(observed(CheckState.SKIPPED, HEAD)).isEqualTo("SKIPPED_PIPELINE_REPORTED");
        assertThat(observed(CheckState.NONE, HEAD)).isEqualTo("NONE_REPORTED");
        assertThat(observed(CheckState.FAILURE, HEAD)).isEqualTo("STATUS_REPORTED");
        assertThat(observed(CheckState.FAILURE, "c".repeat(40))).isEqualTo("NOT_CAPTURED");
        assertThat(observed(null, null)).isEqualTo("NOT_CAPTURED");
    }

    @Test
    void shouldCutTheClosingIssuesAtFiveAndEachBodyWithoutSplittingACharacter() {
        var closing = IntStream.rangeClosed(1, 6)
                .mapToObj(number -> new ClosingIssue(
                        work(number, false, number), "a".repeat(999) + "\uD83D\uDE00 Condition past the cut."))
                .toList();
        lenient()
                .when(tool.closingIssues(eq(WORKSPACE), any(), eq(CHANGE), anyInt()))
                .thenReturn(closing);

        JsonNode entry = inspect(green());

        assertThat(entry.path("closingIssuesStatus").asString()).isEqualTo("TRUNCATED");
        assertThat(entry.path("closingIssues")
                        .valueStream()
                        .map(issue -> issue.path("number").asInt()))
                .containsExactly(1, 2, 3, 4, 5);
        assertThat(texts(entry.path("closingIssues")).getFirst()).hasSize(999);
    }

    @Test
    void shouldNotClaimThatAChangeClosesNothingWhenTheDeveloperCannotReadTheIssues() {
        lenient().when(work.actors(WORKSPACE, DEVELOPER)).thenReturn(List.of(reader(Set.of(Feature.CHANGES))));

        assertThat(inspect(green()).path("closingIssuesStatus").asString()).isEqualTo("UNKNOWN");
    }

    @Test
    void shouldStayWholeJsonUnderTheCapWhenEveryTextIsEscaped() {
        String escaped = "\u0001".repeat(1_000);
        for (int i = 0; i < 10; i++) note(TUTOR, escaped);
        for (int i = 0; i < 5; i++)
            reviews.add(review(new Person(100L + i, "reviewer-" + i, false), "COMMENTED", escaped));
        open(IntStream.range(0, 5).mapToObj(i -> green(30 + i)).toList());

        JsonNode payload = source.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(json.writeValueAsString(payload).length()).isLessThanOrEqualTo(ConversationContextPaths.MAX_CHARS);
        assertThat(payload.path("sizeLimited").asBoolean()).isTrue();
        assertThat(payload.path("notLoaded")).isNotEmpty();
        assertThat(payload.path("pullRequests").size()
                        + payload.path("notLoaded").size())
                .isEqualTo(5);
    }

    @Test
    void shouldNameTheOpenChangesItDidNotLoadWhenThereAreMoreThanFive() {
        open(IntStream.range(0, 6).mapToObj(i -> green(20 + i)).toList());

        JsonNode payload = source.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(payload.path("providerFreshness").asString()).isEqualTo("UNKNOWN");
        assertThat(payload.path("pullRequests")).hasSize(5);
        assertThat(payload.path("notLoaded")
                        .valueStream()
                        .map(change -> change.path("number").asInt()))
                .containsExactly(25);
        assertThat(payload.path("notLoadedTruncated").asBoolean()).isFalse();
    }

    @Test
    void shouldSayThatItKnowsNothingWhenTheToolDoesNotGiveTheChangeOrNoServerIsConnected() {
        lenient().when(tool.change(anyLong(), any(), anyLong())).thenReturn(Optional.empty());
        assertThat(source.inspect(WORKSPACE, DEVELOPER, CHANGE).path("status").asString())
                .isEqualTo("NOT_FOUND");

        lenient().when(work.actors(WORKSPACE, DEVELOPER)).thenReturn(List.of());
        JsonNode unavailable = source.buildPayload(WORKSPACE, DEVELOPER);
        assertThat(unavailable.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(unavailable.has("pullRequests")).isFalse();
    }

    private String decision(@Nullable ReviewDecision decision) {
        return inspect(change(true, "BLOCKED", decision, CheckState.SUCCESS, HEAD))
                .path("reviewDecision")
                .asString();
    }

    private String observed(@Nullable CheckState checks, @Nullable String commit) {
        return inspect(change(true, "CLEAN", null, checks, commit))
                .path("checksObserved")
                .asString();
    }

    private JsonNode inspect(Change change) {
        lenient().when(tool.change(eq(WORKSPACE), any(), eq(CHANGE))).thenReturn(Optional.of(change));
        return source.inspect(WORKSPACE, DEVELOPER, CHANGE).path("pullRequests").get(0);
    }

    private void open(List<Change> changes) {
        lenient().when(tool.openChanges(eq(WORKSPACE), any(), anyInt())).thenReturn(changes);
    }

    private static Reader reader(Set<Feature> features) {
        return new Reader(5L, IntegrationKind.GITLAB, List.of(11L), Map.of(new Source(7L, PROJECT), features));
    }

    private static <T> List<T> page(List<T> rows, int page, int size) {
        return rows.stream().skip((long) page * size).limit(size).toList();
    }

    private static List<String> texts(JsonNode comments) {
        return comments.valueStream()
                .map(comment -> comment.path("body").asString())
                .toList();
    }

    private static Change green() {
        return change(true, "CLEAN", ReviewDecision.APPROVED, CheckState.SUCCESS, HEAD);
    }

    private static Change green(int number) {
        return change(work(number, true, number), true, "CLEAN", null, CheckState.SUCCESS, HEAD, true);
    }

    private static Change change(
            boolean mergeable,
            String state,
            @Nullable ReviewDecision decision,
            @Nullable CheckState checks,
            @Nullable String checkedCommit) {
        return change(mergeable, state, decision, checks, checkedCommit, true);
    }

    private static Change change(
            boolean mergeable,
            String state,
            @Nullable ReviewDecision decision,
            @Nullable CheckState checks,
            @Nullable String checkedCommit,
            boolean whole) {
        return change(work(CHANGE, true, 1), mergeable, state, decision, checks, checkedCommit, whole);
    }

    private static Change change(
            Work work,
            boolean mergeable,
            String state,
            @Nullable ReviewDecision decision,
            @Nullable CheckState checks,
            @Nullable String checkedCommit,
            boolean whole) {
        return new Change(
                work,
                null,
                whole,
                false,
                null,
                TEN,
                mergeable,
                state,
                decision == null ? null : decision.name(),
                "main",
                "topic",
                HEAD,
                checks == null ? null : checks.name(),
                checkedCommit,
                null,
                null,
                null);
    }

    private static Work work(long id, boolean change, int number) {
        return new Work(
                id,
                change,
                number,
                "Title",
                null,
                PROJECT,
                "course/intro",
                "OPEN",
                false,
                false,
                STUDENT,
                TEN,
                TEN,
                null,
                null,
                change);
    }

    private static Review review(@Nullable Person reviewer, String state, String body) {
        return new Review(reviewer, state, false, TEN, null, null, body);
    }

    private long note(@Nullable Person author, @Nullable String body) {
        long id = nativeIds++;
        notes.addFirst(new Comment(id, author, body, TEN.plusSeconds(id), null));
        return id;
    }

    private CodeThread thread(String state) {
        return new CodeThread(nativeIds++, state, "RESOLVED".equals(state) ? "student" : null, "Main.java", 3, false);
    }

    private long reply(CodeThread thread, @Nullable Person author, @Nullable String body) {
        long id = nativeIds++;
        threads.add(new ThreadComment(thread, new Comment(id, author, body, TEN.plusSeconds(id), null), null));
        return id;
    }
}
