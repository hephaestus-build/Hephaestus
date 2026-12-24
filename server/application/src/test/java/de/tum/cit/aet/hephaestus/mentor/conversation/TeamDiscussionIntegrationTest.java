package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.FrozenResults;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.ChoiceProblems;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The discussion of a team review, as its readers read it (ADR 0167 decision 3): who may read it, what an erased
 * member's message shows, and when a message of Hephaestus reads as stale.
 */
class TeamDiscussionIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private WebTestClient web;

    @Autowired
    private ChoiceProblems choices;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private TeamDiscussionReader discussions;

    @Autowired
    private SqlStatementCounter statements;

    /** A member of the team who submits the versions, so that an erasure of the author does not also end them. */
    private long classmate;

    private UUID review;
    private UUID discussion;

    @BeforeEach
    void openADiscussion() {
        teamMentoring(place, true);
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        review = availableTeamReview(classmate).review();
        discussion = thread(place, team, review);
    }

    @Test
    void shouldReadTheDiscussionOldestFirstAsAMemberOfTheTeam() {
        var seen = teamProblem(place, team, classmate);
        UUID question = insert(onThread(member(1)));
        UUID feedback = feedback(2, seen);

        var body = read(author, review).expectStatus().isOk().expectBody();

        body.jsonPath("$.threadId").isEqualTo(discussion.toString());
        body.jsonPath("$.entries.content.length()").isEqualTo(2);
        body.jsonPath("$.entries.nextCursor").doesNotExist();
        body.jsonPath("$.entries.content[0].kind").isEqualTo("MEMBER");
        body.jsonPath("$.entries.content[0].id").isEqualTo(question.toString());
        body.jsonPath("$.entries.content[0].seq").isEqualTo(1);
        body.jsonPath("$.entries.content[0].member.text").isEqualTo("We keep it");
        body.jsonPath("$.entries.content[0].member.deleted").isEqualTo(false);
        body.jsonPath("$.entries.content[0].member.author.you").isEqualTo(true);
        body.jsonPath("$.entries.content[0].member.author.former").isEqualTo(false);
        body.jsonPath("$.entries.content[1].kind").isEqualTo("REVIEW_FEEDBACK");
        body.jsonPath("$.entries.content[1].id").isEqualTo(feedback.toString());
        body.jsonPath("$.entries.content[1].mentor.status").isEqualTo("COMPOSED");
        body.jsonPath("$.entries.content[1].mentor.body").isEqualTo("Look at the label");
        // The cited result points at no element, so there is no place to list.
        body.jsonPath("$.entries.content[1].mentor.citations.length()").isEqualTo(0);
        body.jsonPath("$.entries.content[1].mentor.choicePoint.problemId")
                .isEqualTo(seen.problem().toString());
        body.jsonPath("$.entries.content[1].mentor.choicePoint.options.length()")
                .isEqualTo(2);
        body.jsonPath("$.entries.content[1].mentor.answerUse.observations").isEqualTo(1);

        // The result and practice behind the choice, only in its own workspace.
        assertThat(choices.findIn(place.id(), List.of(seen.problem())))
                .containsOnlyKeys(seen.problem())
                .containsEntry(seen.problem(), new ChoiceProblems.Evidence(seen.result(), seen.practice()));
        assertThat(choices.findIn(place.id(), List.of(UUID.randomUUID())))
                .as("an unknown problem")
                .isEmpty();
        assertThat(choices.findIn(place.id() + 1_000_000, List.of(seen.problem())))
                .as("another workspace")
                .isEmpty();
    }

    /**
     * Only a current member reads: an administrator or owner outside the team, and a member after they leave, read
     * nothing. A member who joined later reads the history. A read records nothing.
     */
    @Test
    void shouldAnswerEveryReaderButACurrentMemberAsForAnUnknownReview() {
        insert(onThread(member(1)));
        long outsider = member(WorkspaceRole.MEMBER);
        assertThat(notFound(outsider, review))
                .as("a member of the workspace outside the team")
                .isEqualTo(notFound(author, UUID.randomUUID()));

        Place elsewhere = place();
        teamMentoring(elsewhere, true);
        memberships.createMembership(elsewhere.workspace(), author, WorkspaceRole.MEMBER);
        UUID theirTeam = team(elsewhere, author);
        UUID theirReview = teamReview(elsewhere, theirTeam);
        thread(elsewhere, theirTeam, theirReview);

        assertThat(notFound(author, theirReview))
                .as("a review of another workspace")
                .isEqualTo(notFound(author, UUID.randomUUID()));

        for (var role : new WorkspaceRole[] {WorkspaceRole.ADMIN, WorkspaceRole.OWNER}) {
            long staff = member(role);
            read(staff, review).expectStatus().isNotFound().expectBody(Void.class);
            addToTeam(place, team, staff);
            read(staff, review).expectStatus().isOk().expectBody(Void.class);
        }

        long late = account(place, Account.Status.ACTIVE);

        read(late, review).expectStatus().isNotFound().expectBody(Void.class);
        addToTeam(place, team, late);
        read(late, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[0].member.text")
                .isEqualTo("We keep it");

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, late);
        read(late, review).expectStatus().isNotFound().expectBody(Void.class);

        UUID other = availableTeamReview(classmate).review();

        var body = read(author, other).expectStatus().isOk().expectBody();

        body.jsonPath("$.threadId").doesNotExist();
        body.jsonPath("$.entries.content.length()").isEqualTo(0);

        long before = lastSeq();
        var firstRead = read(author, review).expectBody().returnResult().getResponseBody();
        var secondRead = read(author, review).expectBody().returnResult().getResponseBody();

        assertThat(new String(Objects.requireNonNull(secondRead), StandardCharsets.UTF_8))
                .isEqualTo(new String(Objects.requireNonNull(firstRead), StandardCharsets.UTF_8));
        assertThat(lastSeq()).isEqualTo(before);
    }

    @Test
    void shouldReadOnlyThePostsFromTheSnapshotThatAdmittedTheMember() throws Exception {
        UUID before = insert(onThread(member(1)));
        // The guard reads no team_message rows. The page waits for this transaction after the guard has
        // read.
        var change = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.execute("LOCK TABLE team_message IN ACCESS EXCLUSIVE MODE");
            jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, author);
            insertRow(onThread(with(member(2), "author_account_id", classmate)));
        });
        var inFlight = CompletableFuture.supplyAsync(
                () -> read(author, review).expectStatus().isOk().expectBody(), Thread::startVirtualThread);

        change.commitAfter(inFlight, () -> assertThat(inFlight).isNotDone());
        var body = inFlight.get(20, TimeUnit.SECONDS);

        body.jsonPath("$.entries.content.length()").isEqualTo(1);
        body.jsonPath("$.entries.content[0].id").isEqualTo(before.toString());
        read(author, review).expectStatus().isNotFound().expectBody(Void.class);
        read(classmate, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content.length()")
                .isEqualTo(2);
    }

    @Test
    void shouldKeepAFrozenResultHiddenWhenItsErasureFinishesDuringTheRead() throws Exception {
        var seen = teamProblem(place, team, classmate);
        answerFromGuidance(seen);
        UUID cited = insert(onThread(composed("ANSWER", 2)));
        rest(
                with(source(cited, 0, "RESULT", seen.result()), "cited", true),
                source(cited, 1, "VERSION", seen.version()));
        UUID request = freezeResult(seen.result(), "ERASING");
        // The page waits for this transaction after the guard has taken the read's snapshot.
        var finish = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.execute("LOCK TABLE team_message IN ACCESS EXCLUSIVE MODE");
            complete(request);
        });
        var inFlight = CompletableFuture.supplyAsync(
                () -> read(author, review).expectStatus().isOk().expectBody(), Thread::startVirtualThread);

        finish.commitAfter(inFlight, () -> assertThat(inFlight).isNotDone());
        var body = inFlight.get(20, TimeUnit.SECONDS);

        assertStale(body, 0);
        assertStale(body, 1);
        // The committed state hides nothing here, so only the read's own snapshot kept the freeze.
        read(author, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[1].mentor.status")
                .isEqualTo("COMPOSED");
    }

    @Test
    void shouldShowAnErasedMembersMessageAsDeletedWithNoAuthorAndStaleWhatRestsOnIt() {
        UUID question = insert(onThread(member(1)));
        UUID answer = insert(onThread(composed("ANSWER", 2)));
        rest(source(answer, 0, "MESSAGE", question));
        var seen = teamProblem(place, team, classmate);
        feedback(3, seen);
        jdbc.update(
                "UPDATE team_message SET author_account_id = NULL, body = NULL, redacted_at = now() WHERE id = ?",
                question);
        end(seen.version(), "state = 'WITHDRAWN', title = NULL");

        var body = read(classmate, review).expectStatus().isOk().expectBody();

        body.jsonPath("$.entries.content[0].member.deleted").isEqualTo(true);
        body.jsonPath("$.entries.content[0].member.author").doesNotExist();
        body.jsonPath("$.entries.content[0].member.text").doesNotExist();
        body.jsonPath("$.entries.content[1].mentor.status").isEqualTo("STALE");
        body.jsonPath("$.entries.content[1].mentor.body").doesNotExist();
        body.jsonPath("$.entries.content[1].mentor.answerUse.messages").isEqualTo(0);
        // The withdrawal redacted the feedback, whatever its stored status says.
        body.jsonPath("$.entries.content[2].mentor.status").isEqualTo("STALE");
        body.jsonPath("$.entries.content[2].mentor.body").doesNotExist();
    }

    @Test
    void shouldHideTheMessageAndItsQuoteWhileTheAuthorsErasureIsPending() {
        UUID question = insert(onThread(member(1)));
        UUID answer = insert(onThread(composed("ANSWER", 2)));
        rest(source(answer, 0, "MESSAGE", question));

        deleting(author);

        var body = read(classmate, review).expectStatus().isOk().expectBody();
        assertThat(row(question)).containsEntry("body", "We keep it");
        assertThat(row(answer)).containsEntry("redacted_at", null);
        body.jsonPath("$.entries.content[0].member.deleted").isEqualTo(true);
        body.jsonPath("$.entries.content[0].member.author").doesNotExist();
        body.jsonPath("$.entries.content[0].member.text").doesNotExist();
        assertStale(body, 1);
    }

    @Test
    void shouldHideEveryQuoteOfAnExpiredSourceAcrossPages() {
        var seen = teamProblem(place, team, classmate);
        UUID feedback = feedback(1, seen);
        UUID answer = insert(onThread(composed("ANSWER", 2)));
        rest(source(answer, 0, "MESSAGE", feedback));
        UUID nested = insert(onThread(composed("ANSWER", 3)));
        rest(source(nested, 0, "MESSAGE", answer));
        var first = read(author, review, 2, null).expectStatus().isOk().expectBody();
        first.jsonPath("$.entries.content[1].mentor.status").isEqualTo("COMPOSED");
        String cursor = cursor(first);

        end(seen.version(), "expires_at = now() - interval '1 minute'");

        assertThat(row(feedback)).containsEntry("redacted_at", null);
        assertThat(row(nested)).containsEntry("redacted_at", null);
        var again = read(author, review, 2, null).expectStatus().isOk().expectBody();
        assertStale(again, 0);
        assertStale(again, 1);
        var next = read(author, review, 2, cursor).expectStatus().isOk().expectBody();
        next.jsonPath("$.entries.content[0].id").isEqualTo(nested.toString());
        assertStale(next, 0);
    }

    /**
     * An erasure that holds a result hides what cites the result or its problem, and what uses guidance that rests on
     * it, until the erasure is over. An expired version hides the same without a write.
     */
    @Test
    void shouldHideWhatRestsOnAHeldResultOrAnExpiredVersionAlsoThroughGuidance() {
        var guided = teamProblem(place, team, classmate);
        UUID answer = answerFromGuidance(guided);
        var seen = teamProblem(place, team, classmate, "key:problem-2");
        UUID result = insert(onThread(composed("ANSWER", 2)));
        rest(
                with(source(result, 0, "RESULT", seen.result()), "cited", true),
                source(result, 1, "VERSION", seen.version()));
        UUID problem = insert(onThread(composed("ANSWER", 3)));
        rest(source(problem, 0, "PROBLEM", seen.problem()), source(problem, 1, "VERSION", seen.version()));
        UUID first = insert(onThread(composed("ANSWER", 4)));
        UUID second = insert(onThread(composed("ANSWER", 5)));
        rest(source(first, 0, "MESSAGE", second), source(second, 0, "MESSAGE", first));
        assertComposedUntil(3, "no erasure and no end, but circular sources");

        UUID failed = freezeResult(guided.result(), "FAILED");
        assertThat(row(answer)).containsEntry("redacted_at", null);
        assertStale(read(author, review).expectStatus().isOk().expectBody(), 0);
        complete(failed);
        assertComposedUntil(3, "the erasure is complete");

        end(guided.version(), "expires_at = now() - interval '1 minute'");
        assertThat(row(answer)).containsEntry("redacted_at", null);
        var expired = read(author, review).expectStatus().isOk().expectBody();
        assertStale(expired, 0);
        expired.jsonPath("$.entries.content[1].mentor.status").isEqualTo("COMPOSED");
        expired.jsonPath("$.entries.content[2].mentor.status").isEqualTo("COMPOSED");

        freezeResult(seen.result(), "ERASING");
        var held = read(author, review).expectStatus().isOk().expectBody();
        assertStale(held, 1);
        assertStale(held, 2);
    }

    /** The first {@code composed} messages are shown, and each later one is stale. */
    private void assertComposedUntil(int composed, String when) {
        var body = read(author, review).expectStatus().isOk().expectBody();
        for (int index = 0; index < composed; index++) {
            body.jsonPath("$.entries.content[" + index + "].mentor.status")
                    .value(status -> assertThat(status).as(when).isEqualTo("COMPOSED"));
        }
        for (int index = composed; index < 5; index++) assertStale(body, index);
    }

    private void complete(UUID request) {
        jdbc.update(
                "UPDATE person_data_request SET state = 'COMPLETE', completed_at = now(), selections_json = NULL"
                        + " WHERE id = ?",
                request);
    }

    @Test
    void shouldHideAnAnchorFromAnotherTeamAndReadOnlyCitedElements() {
        var own = anchored(team, "Our label");
        var other = anchored(team(place, classmate), "Their label");
        var seen = own.seen();
        UUID ours = own.snapshot();
        UUID theirs = other.snapshot();
        UUID invalid = insert(onThread(composed("ANSWER", 1)));
        UUID valid = insert(onThread(composed("ANSWER", 2)));
        cite(invalid, seen, theirs);
        cite(valid, seen, ours);

        var body = read(author, review).expectStatus().isOk().expectBody();
        assertStale(body, 0);
        body.jsonPath("$.entries.content[1].mentor.citations[0].anchor.label").isEqualTo("Our label");
        body.jsonPath("$.entries.content[1].mentor.citations[0].anchor.snapshotId")
                .isEqualTo(ours.toString());

        var reads = statements.measure(() -> discussions.read(place.id(), review, author, null, 50));
        assertThat(reads.sql())
                .filteredOn(sql -> sql.toLowerCase(Locale.ROOT).contains("from team_element"))
                .singleElement()
                .asString()
                .contains("e.element_id = wanted.element_id");
    }

    @Test
    void shouldReadTheCurrentMembershipOfThePagesAuthorsTogether() {
        insert(onThread(member(1)));
        insert(onThread(with(member(2), "author_account_id", classmate)));
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, classmate);

        var reads = statements.measure(() -> discussions.read(place.id(), review, author, null, 50));

        assertThat(reads.sql())
                .filteredOn(sql -> sql.toLowerCase(Locale.ROOT).contains("from project_team_member"))
                .as("the audience guard's check and one batch for the authors")
                .hasSize(2);
        var body = read(author, review).expectStatus().isOk().expectBody();
        body.jsonPath("$.entries.content[0].member.author.former").isEqualTo(false);
        body.jsonPath("$.entries.content[1].member.author.former").isEqualTo(true);
    }

    @Test
    void shouldPageForwardAndRefuseMalformedCursorsAndCursorsFromAnotherDiscussion() {
        insert(onThread(member(1)));
        insert(onThread(member(2)));
        insert(onThread(member(3)));

        var first = read(author, review, 2, null).expectStatus().isOk().expectBody();
        first.jsonPath("$.entries.content.length()").isEqualTo(2);
        String cursor = cursor(first);

        UUID other = availableTeamReview(classmate).review();
        UUID otherThread = thread(place, team, other);
        insert(with(member(1), "thread_id", otherThread));
        read(author, other, 2, cursor).expectStatus().isBadRequest().expectBody(Void.class);

        read(author, review, 2, cursor)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content.length()")
                .isEqualTo(1)
                .jsonPath("$.entries.content[0].seq")
                .isEqualTo(3)
                .jsonPath("$.entries.nextCursor")
                .doesNotExist();
        read(author, review, 2, "not-a-cursor").expectStatus().isBadRequest().expectBody(Void.class);
    }

    @Test
    void shouldAnswerAsForAnUnknownReviewWhileTeamMentoringIsOffAndOnceItsWorkIsGone() {
        var seen = teamProblem(place, team, classmate);
        insert(onThread(member(1)));
        feedback(2, seen);
        var before = read(author, review).expectStatus().isOk().expectBody();
        before.jsonPath("$.entries.content[1].mentor.choicePoint.problemId")
                .isEqualTo(seen.problem().toString());
        String shown = body(before);
        long seq = lastSeq();

        teamMentoring(place, false);

        assertThat(notFound(author, review))
                .as("the discussion and its choice, while team mentoring is off")
                .isEqualTo(notFound(author, UUID.randomUUID()));
        assertThat(lastSeq()).isEqualTo(seq);

        teamMentoring(place, true);

        assertThat(body(read(author, review).expectStatus().isOk().expectBody()))
                .isEqualTo(shown);

        var withdrawn = availableTeamReview(classmate);
        insert(with(member(1), "thread_id", thread(place, team, withdrawn.review())));
        read(author, withdrawn.review()).expectStatus().isOk().expectBody(Void.class);
        end(withdrawn.version(), "state = 'WITHDRAWN', title = NULL");
        assertThat(notFound(author, withdrawn.review()))
                .as("the reviewed version was withdrawn")
                .isEqualTo(notFound(author, UUID.randomUUID()));

        read(author, review).expectStatus().isOk().expectBody(Void.class);
        deleting(classmate);
        assertThat(notFound(author, review))
                .as("the submitter of the work is restricted")
                .isEqualTo(notFound(author, UUID.randomUUID()));
    }

    @Test
    void shouldReadAsStaleWhatCitesTheWorkOfARestrictedSubmitter() {
        long other = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, other);
        var seen = teamProblem(place, team, other);
        UUID result = insert(onThread(composed("ANSWER", 1)));
        rest(
                with(source(result, 0, "RESULT", seen.result()), "cited", true),
                source(result, 1, "VERSION", seen.version()));
        UUID problem = insert(onThread(composed("ANSWER", 2)));
        rest(source(problem, 0, "PROBLEM", seen.problem()), source(problem, 1, "VERSION", seen.version()));
        UUID version = insert(onThread(composed("ANSWER", 3)));
        rest(source(version, 0, "VERSION", seen.version()));
        UUID earlier = insert(onThread(composed("ANSWER", 4)));
        rest(source(earlier, 0, "REVIEW", seen.review()), source(earlier, 1, "VERSION", seen.version()));
        UUID decided = teams.decision(place.workspace(), team, seen.version(), seen.practice(), author);
        UUID decision = insert(onThread(composed("ANSWER", 5)));
        rest(source(decision, 0, "DECISION", decided));
        var clean = teamProblem(place, team, classmate, "key:problem-2");
        UUID unaffected = insert(onThread(composed("ANSWER", 6)));
        rest(
                with(source(unaffected, 0, "RESULT", clean.result()), "cited", true),
                source(unaffected, 1, "VERSION", clean.version()));
        var before = read(author, review).expectStatus().isOk().expectBody();
        for (int index = 0; index < 6; index++)
            before.jsonPath("$.entries.content[" + index + "].mentor.status").isEqualTo("COMPOSED");

        deleting(other);

        var body = read(author, review).expectStatus().isOk().expectBody();
        for (int index = 0; index < 5; index++) assertStale(body, index);
        body.jsonPath("$.entries.content[5].mentor.status").isEqualTo("COMPOSED");
    }

    private void teamMentoring(Place in, boolean on) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", on, in.id());
    }

    private static String body(WebTestClient.BodyContentSpec body) {
        return new String(Objects.requireNonNull(body.returnResult().getResponseBody()), StandardCharsets.UTF_8);
    }

    private long lastSeq() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT last_seq FROM team_thread WHERE id = ?", Long.class, discussion));
    }

    private UUID feedback(int seq, Chosen seen) {
        UUID id = insert(onThread(withChoice(composed("REVIEW_FEEDBACK", seq), seen)));
        rest(with(source(id, 2, "RESULT", seen.result()), "cited", true));
        return id;
    }

    private Map<String, @Nullable Object> onThread(Map<String, @Nullable Object> row) {
        return with(row, "thread_id", discussion);
    }

    private UUID answerFromGuidance(Chosen seen) {
        jdbc.update("UPDATE review SET sealed_at = now() WHERE id = ? AND sealed_at IS NULL", seen.review());
        UUID advice = teams.advice(place.workspace(), team, seen.practice());
        UUID revision = teams.revision(place.workspace(), team, advice);
        teams.source(place.workspace(), team, revision, seen.result(), seen.problem(), seen.version());
        UUID answer = insert(onThread(composed("ANSWER", 1)));
        rest(source(answer, 0, "ADVICE", revision));
        return answer;
    }

    private UUID freezeResult(UUID result, String state) {
        return FrozenResults.freeze(jdbc, state, place.id(), result);
    }

    private void cite(UUID answer, Chosen seen, UUID snapshot) {
        var cited = with(
                anchored(with(source(answer, 0, "RESULT", seen.result()), "cited", true)),
                "anchor_snapshot_id",
                snapshot);
        rest(cited, source(answer, 1, "VERSION", seen.version()));
    }

    private record Anchored(Chosen seen, UUID snapshot) {}

    /** A problem with a snapshot of its version: the database takes a snapshot only with its new version. */
    private Anchored anchored(UUID teamId, String label) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var seen = teamProblem(place, teamId, classmate);
            return new Anchored(seen, snapshot(seen.version(), label));
        }));
    }

    private UUID snapshot(UUID version, String label) {
        UUID snapshot = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,
                media_type, content_sha256, source_how, limitations)
            VALUES (?, ?, ?, 'board', 'MAIN', 'PLUGIN_CAPTURE', 'board'::bytea, 'application/json',
                encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]')
            """, snapshot, place.id(), version);
        jdbc.update("""
            INSERT INTO team_element(id, workspace_id, snapshot_id, element_id, kind, label, text,
                first_line, last_line)
            VALUES (gen_random_uuid(), ?, ?, 'cell-1', 'sticky', ?, 'A line', 1, 1),
                   (gen_random_uuid(), ?, ?, 'cell-2', 'sticky', 'Uncited', 'Other line', 2, 2)
            """, place.id(), snapshot, label, place.id(), snapshot);
        return snapshot;
    }

    private static void assertStale(WebTestClient.BodyContentSpec body, int index) {
        String mentor = "$.entries.content[" + index + "].mentor";
        body.jsonPath(mentor + ".status").isEqualTo("STALE");
        body.jsonPath(mentor + ".body").doesNotExist();
        body.jsonPath(mentor + ".citations.length()").isEqualTo(0);
        body.jsonPath(mentor + ".choicePoint").doesNotExist();
        body.jsonPath(mentor + ".revisits.length()").isEqualTo(0);
    }

    private static String cursor(WebTestClient.BodyContentSpec body) {
        return new String(Objects.requireNonNull(body.returnResult().getResponseBody()), StandardCharsets.UTF_8)
                .replaceAll(".*\"nextCursor\":\"([^\"]+)\".*", "$1");
    }

    private String notFound(long reader, UUID reviewId) {
        return shapeOf(Objects.requireNonNull(read(reader, reviewId)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .returnResult()
                .getResponseBody()));
    }

    private WebTestClient.ResponseSpec read(long reader, UUID reviewId) {
        return read(reader, reviewId, 50, null);
    }

    private WebTestClient.ResponseSpec read(long reader, UUID reviewId, int size, @Nullable String cursor) {
        return web.get()
                .uri(builder -> {
                    builder.path("/workspaces/{slug}/reviews/{id}/discussion").queryParam("size", size);
                    if (cursor != null) builder.queryParam("cursor", cursor);
                    return builder.build(place.workspace().getWorkspaceSlug(), reviewId);
                })
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + reader))
                .exchange();
    }

    private long member(WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Outsider", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(place.workspace(), id, role);
        return id;
    }
}
