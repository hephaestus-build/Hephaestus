package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.ChoiceProblems;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
    private UUID reviewedVersion;
    private UUID discussion;

    @BeforeEach
    void openADiscussion() {
        teamMentoring(place, true);
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        var reviewed = availableTeamReview(classmate);
        review = reviewed.review();
        reviewedVersion = reviewed.version();
        discussion = thread(place, team, review);
    }

    @Test
    void shouldShowOnlyReviewFeedbackWithoutRevealingOtherMessagesOrDecisions() {
        var seen = teamProblem(place, team, classmate);
        UUID question = insert(onThread(member(1)));
        UUID reply = insert(onThread(composed("ANSWER", 2)));
        rest(source(reply, 0, "MESSAGE", question));
        UUID feedback = feedback(3, seen);

        var body = read(author, review).expectStatus().isOk().expectBody();

        body.jsonPath("$.threadId").isEqualTo(discussion.toString());
        body.jsonPath("$.entries.content.length()").isEqualTo(1);
        body.jsonPath("$.entries.nextCursor").doesNotExist();
        body.jsonPath("$.entries.content[0].seq").isEqualTo(1);
        body.jsonPath("$.entries.content[0].member").doesNotExist();
        body.jsonPath("$.entries.content[0].choicePoint").doesNotExist();
        body.jsonPath("$.entries.content[0].revisits").doesNotExist();
        body.jsonPath("$.entries.content[0].id").isEqualTo(feedback.toString());
        body.jsonPath("$.entries.content[0].status").isEqualTo("COMPOSED");
        body.jsonPath("$.entries.content[0].body").isEqualTo("Look at the label");
        // The cited result points at no element, so there is no place to list.
        body.jsonPath("$.entries.content[0].citations.length()").isEqualTo(0);
        body.jsonPath("$.entries.content[0].answerUse.observations").isEqualTo(1);
    }

    @Test
    void shouldHaveNoTeamQuestionOrDecisionRoutes() {
        String workspace = "/workspaces/" + place.workspace().getWorkspaceSlug();
        String questions = workspace + "/reviews/" + review + "/discussion/questions";
        String decisions = workspace + "/team-projects/" + team + "/decisions";
        UUID old = insert(onThread(member(1)));
        for (var call : List.of(
                web.post().uri(questions),
                web.delete().uri(questions + "/" + old),
                web.get().uri(decisions),
                web.post().uri(decisions))) {
            call.headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + author))
                    .exchange()
                    .expectStatus()
                    .isNotFound();
        }
        assertThat(row(old)).containsEntry("body", "We keep it");
    }

    @Test
    void shouldAnswerEveryOtherReaderAsForAnUnknownReview() {
        insert(onThread(member(1)));
        long outsider = member(WorkspaceRole.MEMBER);
        assertThat(notFound(outsider, review))
                .as("a member of the workspace outside the team")
                .isEqualTo(notFound(author, UUID.randomUUID()));
    }

    @Test
    void shouldAnswerAReviewOfAnotherWorkspaceAsForAnUnknownReview() {
        Place elsewhere = place();
        teamMentoring(elsewhere, true);
        memberships.createMembership(elsewhere.workspace(), author, WorkspaceRole.MEMBER);
        UUID theirTeam = team(elsewhere, author);
        UUID theirReview = teamReview(elsewhere, theirTeam);
        thread(elsewhere, theirTeam, theirReview);

        assertThat(notFound(author, theirReview)).isEqualTo(notFound(author, UUID.randomUUID()));
    }

    @Test
    void shouldReadForAnAdminOrOwnerOnlyWhileTheyAreInTheTeam() {
        insert(onThread(member(1)));

        for (var role : new WorkspaceRole[] {WorkspaceRole.ADMIN, WorkspaceRole.OWNER}) {
            long staff = member(role);
            read(staff, review).expectStatus().isNotFound().expectBody(Void.class);
            addToTeam(place, team, staff);
            read(staff, review).expectStatus().isOk().expectBody(Void.class);
        }
    }

    @Test
    void shouldReadTheHistoryBeforeTheyJoinedAndAnswer404TheNextReadAfterTheyLeave() {
        feedback(1, teamProblem(place, team, classmate));
        long late = account(place, Account.Status.ACTIVE);

        read(late, review).expectStatus().isNotFound().expectBody(Void.class);
        addToTeam(place, team, late);
        read(late, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[0].body")
                .isEqualTo("Look at the label");

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, late);
        read(late, review).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldReadOnlyThePostsFromTheSnapshotThatAdmittedTheMember() throws Exception {
        var problem = teamProblem(place, team, classmate);
        var change = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.execute("LOCK TABLE team_message IN ACCESS EXCLUSIVE MODE");
            jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, author);
            feedback(1, problem);
        });
        var inFlight = CompletableFuture.supplyAsync(
                () -> read(author, review).expectStatus().isOk().expectBody());

        change.commitAfter(inFlight, () -> assertThat(inFlight).isNotDone());
        var body = inFlight.get(20, TimeUnit.SECONDS);

        body.jsonPath("$.entries.content.length()").isEqualTo(0);
        read(author, review).expectStatus().isNotFound().expectBody(Void.class);
        read(classmate, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[0].status")
                .isEqualTo("COMPOSED");
    }

    @Test
    void shouldKeepAFrozenResultHiddenWhenItsErasureFinishesDuringTheRead() throws Exception {
        var seen = teamProblem(place, team, classmate);
        UUID cited = insert(onThread(composed("REVIEW_FEEDBACK", 1)));
        rest(
                with(source(cited, 0, "RESULT", seen.result()), "cited", true),
                source(cited, 1, "VERSION", seen.version()));
        UUID request = freezeResult(seen.result(), "ERASING");
        // The page waits for this transaction after the guard has taken the read's snapshot.
        var finish = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.execute("LOCK TABLE team_message IN ACCESS EXCLUSIVE MODE");
            jdbc.update(
                    "UPDATE person_data_request SET state = 'COMPLETE', completed_at = now(), selections_json = NULL"
                            + " WHERE id = ?",
                    request);
        });
        var inFlight = CompletableFuture.supplyAsync(
                () -> read(author, review).expectStatus().isOk().expectBody());

        finish.commitAfter(inFlight, () -> assertThat(inFlight).isNotDone());
        var body = inFlight.get(20, TimeUnit.SECONDS);

        assertStale(body, 0);
        // The committed state hides nothing here, so only the read's own snapshot kept the freeze.
        read(author, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[0].status")
                .isEqualTo("COMPOSED");
    }

    @Test
    void shouldHideAnErasedMemberMessageAndWithholdWhatRestsOnIt() {
        UUID question = insert(onThread(member(1)));
        UUID answer = insert(onThread(composed("REVIEW_FEEDBACK", 2)));
        rest(source(answer, 0, "MESSAGE", question));
        jdbc.update(
                "UPDATE team_message SET author_account_id = NULL, body = NULL, redacted_at = now() WHERE id = ?",
                question);

        var body = read(classmate, review).expectStatus().isOk().expectBody();

        body.jsonPath("$.entries.content.length()").isEqualTo(1);
        assertStale(body, 0);
    }

    @Test
    void shouldHideTheMessageAndItsQuoteWhileTheAuthorsErasureIsPending() {
        UUID question = insert(onThread(member(1)));
        UUID answer = insert(onThread(composed("REVIEW_FEEDBACK", 2)));
        rest(source(answer, 0, "MESSAGE", question));

        deleting(author);

        var body = read(classmate, review).expectStatus().isOk().expectBody();
        assertThat(row(question)).containsEntry("body", "We keep it");
        assertThat(row(answer)).containsEntry("redacted_at", null);
        body.jsonPath("$.entries.content.length()").isEqualTo(1);
        assertStale(body, 0);
    }

    @Test
    void shouldHideFeedbackThatIndirectlyQuotesAnExpiredSource() {
        var seen = teamProblem(place, team, classmate);
        UUID feedback = insert(onThread(composed("ANSWER", 1)));
        rest(source(feedback, 0, "VERSION", seen.version()));
        UUID answer = insert(onThread(composed("ANSWER", 2)));
        rest(source(answer, 0, "MESSAGE", feedback));
        UUID nested = insert(onThread(composed("REVIEW_FEEDBACK", 3)));
        rest(source(nested, 0, "MESSAGE", answer));
        var first = read(author, review, 2, null).expectStatus().isOk().expectBody();
        first.jsonPath("$.entries.content[0].status").isEqualTo("COMPOSED");

        end(seen.version(), "expires_at = now() - interval '1 minute'");

        assertThat(row(nested)).containsEntry("redacted_at", null);
        var next = read(author, review).expectStatus().isOk().expectBody();
        next.jsonPath("$.entries.content[0].id").isEqualTo(nested.toString());
        assertStale(next, 0);
    }

    @Test
    void shouldHideMessagesWithCircularSources() {
        UUID first = insert(onThread(composed("REVIEW_FEEDBACK", 1)));
        UUID second = insert(onThread(composed("ANSWER", 2)));
        rest(source(first, 0, "MESSAGE", second), source(second, 0, "MESSAGE", first));

        var body = read(author, review).expectStatus().isOk().expectBody();
        assertStale(body, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESULT", "PROBLEM"})
    void shouldHideACitedResultAndItsProblemWhileAnErasureHoldsTheResult(String kind) {
        var seen = teamProblem(place, team, classmate);
        UUID result = insert(onThread(composed("REVIEW_FEEDBACK", 1)));
        rest(
                with(source(result, 0, kind, kind.equals("RESULT") ? seen.result() : seen.problem()), "cited", true),
                source(result, 1, "VERSION", seen.version()));
        var before = read(author, review).expectStatus().isOk().expectBody();
        before.jsonPath("$.entries.content[0].status").isEqualTo("COMPOSED");

        freezeResult(seen.result(), "ERASING");

        var body = read(author, review).expectStatus().isOk().expectBody();
        assertStale(body, 0);
    }

    @Test
    void shouldHideAnAnswerWhenTheGuidanceItUsesRestsOnAnExpiredVersion() {
        var seen = teamProblem(place, team, classmate);
        UUID answer = answerFromGuidance(seen);
        read(author, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[0].status")
                .isEqualTo("COMPOSED");

        end(seen.version(), "expires_at = now() - interval '1 minute'");

        assertThat(row(answer)).containsEntry("redacted_at", null);
        assertStale(read(author, review).expectStatus().isOk().expectBody(), 0);
    }

    @Test
    void shouldHideAnAnswerWhenAnErasureHoldsTheResultBehindItsGuidance() {
        var seen = teamProblem(place, team, classmate);
        UUID answer = answerFromGuidance(seen);
        read(author, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[0].status")
                .isEqualTo("COMPOSED");

        freezeResult(seen.result(), "FAILED");

        assertThat(row(answer)).containsEntry("redacted_at", null);
        assertStale(read(author, review).expectStatus().isOk().expectBody(), 0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHideAnAnchorFromAnotherTeamAndReadOnlyCitedElements(boolean ownTeam) {
        var own = anchored(team, "Our label");
        var other = anchored(team(place, classmate), "Their label");
        var seen = own.seen();
        UUID ours = own.snapshot();
        UUID theirs = other.snapshot();
        UUID feedback = insert(onThread(composed("REVIEW_FEEDBACK", 1)));
        cite(feedback, seen, ownTeam ? ours : theirs);
        var body = read(author, review).expectStatus().isOk().expectBody();
        if (!ownTeam) {
            assertStale(body, 0);
            return;
        }
        body.jsonPath("$.entries.content[0].citations[0].anchor.label").isEqualTo("Our label");
        body.jsonPath("$.entries.content[0].citations[0].anchor.snapshotId").isEqualTo(ours.toString());

        var reads = statements.measure(() -> discussions.read(place.id(), review, author, null, 50));
        assertThat(reads.sql())
                .filteredOn(sql -> sql.toLowerCase(Locale.ROOT).contains("from team_element"))
                .singleElement()
                .asString()
                .contains("e.element_id = wanted.element_id");
    }

    @Test
    void shouldReadAMessageAsStaleWhenAVersionItCitesExpiredWithoutAWrite() {
        var seen = teamProblem(place, team, classmate);
        UUID feedback = feedback(1, seen);
        end(seen.version(), "expires_at = now() - interval '1 minute'");

        var body = read(author, review).expectStatus().isOk().expectBody();

        assertThat(row(feedback)).containsEntry("redacted_at", null);
        body.jsonPath("$.entries.content[0].status").isEqualTo("STALE");
        body.jsonPath("$.entries.content[0].body").doesNotExist();
        body.jsonPath("$.entries.content[0].citations.length()").isEqualTo(0);
        body.jsonPath("$.entries.content[0].choicePoint").doesNotExist();
    }

    @Test
    void shouldReadARedactedMessageAsStaleWhateverItsStatusSays() {
        var seen = teamProblem(place, team, classmate);
        feedback(1, seen);
        end(seen.version(), "state = 'WITHDRAWN', title = NULL");

        read(author, review)
                .expectBody()
                .jsonPath("$.entries.content[0].status")
                .isEqualTo("STALE")
                .jsonPath("$.entries.content[0].body")
                .doesNotExist();
    }

    @Test
    void shouldFindTheResultAndPracticeOfAChoiceProblemInItsWorkspace() {
        var seen = teamProblem(place, team, classmate);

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

    @Test
    void shouldRefuseMalformedCursorsAndCursorsFromAnotherDiscussion() {
        feedback(1, teamProblem(place, team, classmate));
        String cursor = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString((discussion + ":1").getBytes(StandardCharsets.UTF_8));

        UUID other = availableTeamReview(classmate).review();
        UUID otherThread = thread(place, team, other);
        insert(with(member(1), "thread_id", otherThread));
        read(author, other, 2, cursor).expectStatus().isBadRequest().expectBody(Void.class);

        read(author, review, 2, cursor)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content.length()")
                .isEqualTo(0)
                .jsonPath("$.entries.nextCursor")
                .doesNotExist();
        read(author, review, 2, "not-a-cursor").expectStatus().isBadRequest().expectBody(Void.class);
    }

    @Test
    void shouldAnswerAsForAnUnknownReviewOnceTheReviewedVersionEnds() {
        insert(onThread(member(1)));
        read(author, review).expectStatus().isOk().expectBody(Void.class);

        end(reviewedVersion, "state = 'WITHDRAWN', title = NULL");

        assertThat(notFound(author, review)).isEqualTo(notFound(author, UUID.randomUUID()));
    }

    @Test
    void shouldAnswerAsForAnUnknownReviewWhileTeamMentoringIsOffAndReadTheSameDiscussionOnceItIsBackOn() {
        var seen = teamProblem(place, team, classmate);
        insert(onThread(member(1)));
        feedback(2, seen);
        var before = read(author, review).expectStatus().isOk().expectBody();
        before.jsonPath("$.entries.content[0].status").isEqualTo("COMPOSED");
        String shown = body(before);
        long seq = lastSeq();

        teamMentoring(place, false);

        assertThat(notFound(author, review))
                .as("review feedback, while team mentoring is off")
                .isEqualTo(notFound(author, UUID.randomUUID()));
        assertThat(lastSeq()).isEqualTo(seq);

        teamMentoring(place, true);

        assertThat(body(read(author, review).expectStatus().isOk().expectBody()))
                .isEqualTo(shown);
    }

    @Test
    void shouldAnswerAsForAnUnknownReviewWhileTheSubmitterOfItsWorkIsRestricted() {
        insert(onThread(member(1)));
        read(author, review).expectStatus().isOk().expectBody(Void.class);

        deleting(classmate);

        assertThat(notFound(author, review)).isEqualTo(notFound(author, UUID.randomUUID()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESULT", "PROBLEM", "VERSION", "REVIEW", "DECISION", "OTHER"})
    void shouldReadAsStaleWhatCitesTheWorkOfARestrictedSubmitter(String kind) {
        long other = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, other);
        var seen = teamProblem(place, team, other);
        UUID id = insert(onThread(composed("REVIEW_FEEDBACK", 1)));
        switch (kind) {
            case "RESULT" ->
                rest(
                        with(source(id, 0, "RESULT", seen.result()), "cited", true),
                        source(id, 1, "VERSION", seen.version()));
            case "PROBLEM" -> rest(source(id, 0, "PROBLEM", seen.problem()), source(id, 1, "VERSION", seen.version()));
            case "VERSION" -> rest(source(id, 0, "VERSION", seen.version()));
            case "REVIEW" -> rest(source(id, 0, "REVIEW", seen.review()), source(id, 1, "VERSION", seen.version()));
            case "DECISION" ->
                rest(source(
                        id,
                        0,
                        "DECISION",
                        teams.decision(place.workspace(), team, seen.version(), seen.practice(), author)));
            case "OTHER" -> {
                var clean = teamProblem(place, team, classmate, "key:problem-2");
                rest(
                        with(source(id, 0, "RESULT", clean.result()), "cited", true),
                        source(id, 1, "VERSION", clean.version()));
            }
            default -> throw new AssertionError(kind);
        }
        read(author, review)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[0].status")
                .isEqualTo("COMPOSED");
        deleting(other);
        var body = read(author, review).expectStatus().isOk().expectBody();
        if (kind.equals("OTHER")) body.jsonPath("$.entries.content[0].status").isEqualTo("COMPOSED");
        else assertStale(body, 0);
    }

    @Test
    void shouldAnswerAReviewWithoutADiscussionWithNoThreadAndNoMessage() {
        UUID other = availableTeamReview(classmate).review();

        var body = read(author, other).expectStatus().isOk().expectBody();

        body.jsonPath("$.threadId").doesNotExist();
        body.jsonPath("$.entries.content.length()").isEqualTo(0);
    }

    @Test
    void shouldRecordNothingWhenItIsRead() {
        insert(onThread(member(1)));
        long before = lastSeq();
        var firstRead = read(author, review).expectBody().returnResult().getResponseBody();
        var secondRead = read(author, review).expectBody().returnResult().getResponseBody();

        assertThat(new String(Objects.requireNonNull(secondRead), StandardCharsets.UTF_8))
                .isEqualTo(new String(Objects.requireNonNull(firstRead), StandardCharsets.UTF_8));
        assertThat(lastSeq()).isEqualTo(before);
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
        UUID answer = insert(onThread(composed("REVIEW_FEEDBACK", 1)));
        rest(source(answer, 0, "ADVICE", revision));
        return answer;
    }

    private UUID freezeResult(UUID result, String state) {
        UUID request = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,
                counts_json, completed_json)
            VALUES (?, ?, now(), now() + interval '1 day', 0, ?, '{}', '{}')
            """, request, state, """
            {"result":{"rows":[{"columns":{"id":"%s","workspace_id":"%d"}}]}}
            """.formatted(result, place.id()));
        return request;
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
        String mentor = "$.entries.content[" + index + "]";
        body.jsonPath(mentor + ".status").isEqualTo("STALE");
        body.jsonPath(mentor + ".body").doesNotExist();
        body.jsonPath(mentor + ".citations.length()").isEqualTo(0);
        body.jsonPath(mentor + ".choicePoint").doesNotExist();
        body.jsonPath(mentor + ".revisits").doesNotExist();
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
