package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which team threads and messages the database admits, how a message changes, and how both go (ADR 0165). Nothing writes
 * them yet, so the rows are written with SQL.
 */
class TeamMessageStorageIntegrationTest extends BaseIntegrationTest {

    private static final String DIGEST = "a".repeat(64);
    private static final String IDENTITY = "key:problem-1";
    private static final String TWO_OPTIONS = """
            {"options": [{"id": "a", "text": "Keep it"}, {"id": "b", "text": "Change it"}]}""";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private TeamMessageRepository messages;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    private final AtomicLong sources = new AtomicLong(1);

    private Place place;
    private long author;
    private UUID team;
    private UUID thread;

    /** A workspace with the review that each fixture review is copied from. */
    private record Place(ReviewIntegrationData.Scenario scenario, UUID baseReview) {
        Workspace workspace() {
            return scenario.workspace();
        }

        long id() {
            return Objects.requireNonNull(workspace().getId());
        }
    }

    /** What a choice names: a problem, its result and its practice. */
    private record Chosen(UUID problem, UUID result, long practice) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        place = place();
        author = account(place, Account.Status.ACTIVE);
        team = team(place, author);
        thread = thread(place, team, teamReview(place, team));
    }

    @Test
    void shouldAdmitOnlyATeamReviewOfTheThreadsOwnTeamAndWorkspace() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        Place elsewhere = place();
        UUID theirTeam = team(elsewhere, account(elsewhere, Account.Status.ACTIVE));

        for (UUID refused : new UUID[] {
            review(place, "PERSONAL", null, "ITEM_REVISION"),
            review(place, "OPERATIONAL", null, "ITEM_REVISION"),
            review(place, null, null, null),
            teamReview(place, otherTeam),
            teamReview(elsewhere, theirTeam)
        }) {
            assertRefused(() -> thread(place, team, refused));
        }
        UUID ownReview = teamReview(place, team);
        assertRefused(() -> thread(elsewhere, team, ownReview));
        assertRefused(() -> thread(place, theirTeam, ownReview));
        assertThat(threads(team)).isOne();
    }

    @Test
    void shouldKeepOneThreadForEachReview() {
        UUID review = teamReview(place, team);
        thread(place, team, review);

        assertRefused(() -> thread(place, team, review));
    }

    @Test
    void shouldRefuseAThreadOfAnotherKindWithoutAReviewOrWithANegativePosition() {
        UUID review = teamReview(place, team);

        assertRefused(() -> insertThread(UUID.randomUUID(), place, team, "TOPIC", review, 0));
        assertRefused(() -> insertThread(UUID.randomUUID(), place, team, "REVIEW", null, 0));
        assertRefused(() -> insertThread(UUID.randomUUID(), place, team, "REVIEW", review, -1));
    }

    @Test
    void shouldChangeAThreadOnlyByRaisingItsLastPosition() {
        assertThat(jdbc.update("UPDATE team_thread SET last_seq = 3 WHERE id = ?", thread))
                .isOne();

        UUID otherReview = teamReview(place, team);
        for (String change : new String[] {
            "last_seq = 3",
            "last_seq = 2",
            "last_seq = 4, created_at = created_at + interval '1 second'",
            "last_seq = 4, review_id = '" + otherReview + "'",
            "created_at = created_at + interval '1 second'"
        }) {
            assertRefused(() -> jdbc.update("UPDATE team_thread SET " + change + " WHERE id = ?", thread));
        }
    }

    @Test
    void shouldAdmitAThreadForAnEarlierReviewOfATeamThatWasRemoved() {
        UUID review = teamReview(place, team);
        remove(team);

        thread(place, team, review);

        assertThat(threads(team)).isEqualTo(2);
    }

    @Test
    void shouldKeepAMessageInItsThreadsTeamAndWorkspaceAtOnePosition() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        Place elsewhere = place();
        var outside = composed("ANSWER", 1);

        assertRefused(() -> insert(with(outside, "team_id", otherTeam)));
        assertRefused(() -> insert(with(outside, "workspace_id", elsewhere.id())));
        assertRefused(() -> insert(with(composed("ANSWER", 1), "seq", 0)));
        insert(member(1));
        assertRefused(() -> insert(composed("ANSWER", 1)));
    }

    @Test
    void shouldAdmitAMemberMessageOfOneToFourThousandCharacters() {
        insert(with(member(1), "body", "a"));
        insert(with(member(2), "body", "a".repeat(4000)));

        assertThat(count("team_id", team)).isEqualTo(2);
    }

    @Test
    void shouldRefuseEveryOtherShapeOfAMemberMessage() {
        var refused = new ArrayList<Map<String, @Nullable Object>>();
        refused.add(with(member(1), "body", ""));
        refused.add(with(member(1), "body", "a".repeat(4001)));
        refused.add(with(member(1), "body", null));
        refused.add(with(member(1), "author_account_id", null));
        refused.add(with(member(1), "redacted_at", Instant.now().toString()));
        refused.add(with(with(with(member(1), "author_account_id", null), "body", null), "redacted_at", "now"));
        Map<String, Object> mentorColumns = Map.of(
                "status",
                "COMPOSED",
                "request_id",
                UUID.randomUUID(),
                "body_digest",
                DIGEST,
                "choice_problem_id",
                UUID.randomUUID(),
                "choice_practice_id",
                1L,
                "choice_problem_identity",
                "key:a",
                "choice",
                TWO_OPTIONS,
                "draft_note",
                "note",
                "revisits",
                "[]");
        for (var column : mentorColumns.entrySet()) {
            refused.add(with(member(1), column.getKey(), column.getValue()));
        }

        for (var row : refused) {
            assertRefused(() -> insert(row));
        }
    }

    @Test
    void shouldRefuseAMentorMessageWithAnAuthorOrWithoutItsRequestAndStatus() {
        for (String kind : new String[] {"REVIEW_FEEDBACK", "ANSWER"}) {
            assertRefused(() -> insert(with(composed(kind, 1), "author_account_id", author)));
            assertRefused(() -> insert(with(composed(kind, 1), "request_id", null)));
            assertRefused(() -> insert(with(composed(kind, 1), "status", null)));
            assertRefused(() -> insert(with(composed(kind, 1), "status", "STALE")));
        }
        assertRefused(() -> insert(with(composed("ANSWER", 1), "kind", "TOPIC")));
    }

    @Test
    void shouldRequireTheBodyAndItsDigestOfAComposedMessage() {
        insert(composed("ANSWER", 1));

        assertRefused(() -> insert(with(composed("ANSWER", 2), "body", null)));
        assertRefused(() -> insert(with(composed("ANSWER", 2), "body_digest", null)));
        assertRefused(() -> insert(with(composed("ANSWER", 2), "body_digest", "A".repeat(64))));
        assertRefused(() -> insert(with(composed("ANSWER", 2), "body_digest", "a".repeat(63))));
    }

    @Test
    void shouldKeepAMessageThatWasNotComposedFreeOfContent() {
        var empty = with(with(composed("REVIEW_FEEDBACK", 1), "status", "NOT_COMPOSED"), "body", null);
        empty = with(empty, "body_digest", null);

        for (var content : List.of(
                with(empty, "body", "text"),
                with(empty, "body_digest", DIGEST),
                withChoice(empty),
                with(empty, "revisits", "[]"))) {
            assertRefused(() -> insert(content));
        }
        insert(empty);
    }

    @Test
    void shouldRefuseAnAnswerThatWasNotComposed() {
        var answer = with(with(composed("ANSWER", 1), "status", "NOT_COMPOSED"), "body", null);

        assertRefused(() -> insert(with(answer, "body_digest", null)));
    }

    @Test
    void shouldPairAChoiceWithItsProblemAndKeepTheProblemsIdsTogether() {
        var chosen = withChoice(composed("REVIEW_FEEDBACK", 1));

        assertRefused(() -> insert(with(chosen, "choice", null)));
        for (String column : new String[] {"choice_problem_id", "choice_practice_id", "choice_problem_identity"}) {
            assertRefused(() -> insert(with(chosen, column, null)));
            var only = composed("REVIEW_FEEDBACK", 1);
            assertRefused(() -> insert(with(only, column, chosen.get(column))));
        }
        insert(chosen);
    }

    @Test
    void shouldRefuseAChoiceForAPracticeInAnotherWorkspace() {
        var foreign = data.scenario();
        assertThat(foreign.workspace().getId()).isNotEqualTo(place.id());
        long foreignPractice = Objects.requireNonNull(foreign.practice().getId());

        var feedback = with(withChoice(composed("REVIEW_FEEDBACK", 1)), "choice_practice_id", foreignPractice);

        assertRefused(() -> insert(feedback));
    }

    @Test
    void shouldAdmitOnlyAChoiceForAProblemOfItsTeamsOwnResult() {
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherTeam = team(place, classmate);
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        UUID theirTeam = team(elsewhere, stranger);
        var personal = data.result(data.onOtherWork(place.scenario()), ResultOutcome.NOT_MET, Instant.now());
        UUID personalProblem = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM problem WHERE result_id = ?", UUID.class, personal.getId()));
        jdbc.update("UPDATE problem SET identity = ? WHERE id = ?", IDENTITY, personalProblem);
        var own = teamProblem(place, team, author);
        var feedback = composed("REVIEW_FEEDBACK", 1);

        for (Chosen refused : new Chosen[] {
            teamProblem(place, otherTeam, classmate),
            teamProblem(elsewhere, theirTeam, stranger),
            new Chosen(personalProblem, personal.getId(), personal.getPracticeId()),
            new Chosen(UUID.randomUUID(), own.result(), own.practice())
        }) {
            assertRefused(() -> insert(withChoice(feedback, refused)));
        }
        assertRefused(() -> insert(with(withChoice(feedback, own), "choice_problem_identity", "key:other")));
        insert(withChoice(feedback, own));
    }

    @Test
    void shouldKeepTheChoiceIdsWhenItsProblemIsDeleted() {
        var problem = teamProblem(place, team, author);
        UUID message = insert(withChoice(composed("REVIEW_FEEDBACK", 1), problem));

        jdbc.update("DELETE FROM result WHERE id = ?", problem.result());
        marked(() -> set(message, "body = NULL, body_digest = NULL, choice = NULL, redacted_at = now()"));

        assertThat(row(message))
                .containsEntry("choice_problem_id", problem.problem())
                .containsEntry("choice_practice_id", problem.practice())
                .containsEntry("choice_problem_identity", IDENTITY);
    }

    @Test
    void shouldAdmitOnlyAChoiceOfTwoOrThreeOptions() {
        String option = "{\"id\": \"a\", \"text\": \"Keep it\"}";
        for (String refused : new String[] {
            "{}",
            "[]",
            "{\"options\": {}}",
            "{\"options\": [" + option + "]}",
            "{\"options\": [" + String.join(",", Collections.nCopies(4, option)) + "]}"
        }) {
            assertRefused(() -> insert(with(withChoice(composed("REVIEW_FEEDBACK", 1)), "choice", refused)));
        }
        insert(withChoice(composed("REVIEW_FEEDBACK", 1)));
        UUID next = thread(place, team, teamReview(place, team));
        var three = with(withChoice(composed("REVIEW_FEEDBACK", 1)), "thread_id", next);
        insert(with(three, "choice", "{\"options\": [" + String.join(",", option, option, option) + "]}"));
    }

    @Test
    void shouldKeepChoicesNotesAndRevisitsOnTheReviewFeedback() {
        assertRefused(() -> insert(withChoice(composed("ANSWER", 1))));
        assertRefused(() -> insert(with(composed("ANSWER", 1), "revisits", "[]")));
        assertRefused(() -> insert(with(composed("ANSWER", 1), "draft_note", "note")));
        assertRefused(() -> insert(with(composed("REVIEW_FEEDBACK", 1), "draft_note", "note")));
        assertRefused(() -> insert(with(composed("REVIEW_FEEDBACK", 1), "revisits", "{}")));

        var feedback = with(withChoice(composed("REVIEW_FEEDBACK", 1)), "draft_note", "note");
        insert(with(feedback, "revisits", "[]"));
    }

    @Test
    void shouldKeepOneReviewFeedbackInAThreadAndOneMessageForARequest() {
        var first = composed("REVIEW_FEEDBACK", 1);
        insert(first);

        assertRefused(() -> insert(composed("REVIEW_FEEDBACK", 2)));
        UUID next = thread(place, team, teamReview(place, team));
        var repeated = with(composed("ANSWER", 1), "thread_id", next);
        assertRefused(() -> insert(with(repeated, "request_id", first.get("request_id"))));
    }

    @Test
    void shouldRefuseAMemberMessageFromSomeoneWhoIsNotAMemberOfTheTeam() {
        long classmate = account(place, Account.Status.ACTIVE);
        team(place, classmate);
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        team(elsewhere, stranger);

        assertRefused(() -> insert(with(member(1), "author_account_id", classmate)));
        assertRefused(() -> insert(with(member(1), "author_account_id", stranger)));
    }

    @Test
    void shouldRefuseAMemberMessageFromAnAccountThatIsNotActive() {
        for (var status : new Account.Status[] {
            Account.Status.UNCLAIMED, Account.Status.BLOCKED, Account.Status.DELETING, Account.Status.DELETED
        }) {
            long account = account(place, Account.Status.ACTIVE);
            addToTeam(place, team, account);
            jdbc.update(
                    "UPDATE account SET status = ?, deleted_at = CASE WHEN ? IN ('DELETING', 'DELETED') THEN now() END"
                            + " WHERE id = ?",
                    status.name(),
                    status.name(),
                    account);

            assertRefused(() -> insert(with(member(1), "author_account_id", account)));
        }
    }

    @Test
    void shouldRefuseAMemberMessageInARemovedTeam() {
        remove(team);

        assertRefused(() -> insert(member(1)));
    }

    @Test
    void shouldEmptyAMessageThatIsInsertedBeforeTheAccountStartsToGo() throws Exception {
        var held = HeldTransaction.holdIn(transactions, jdbc, () -> insert(member(1)));

        var leaving = CompletableFuture.runAsync(() -> deleting(author));
        held.commitAfter(leaving, () -> assertThat(leaving).isNotDone());
        leaving.join();
        personData.eraseForAccount(author);

        assertThat(count("author_account_id", author)).isZero();
        assertThat(count("thread_id", thread)).isOne();
    }

    @Test
    void shouldRefuseAMessageThatWaitsForTheAccountToStartToGo() throws Exception {
        var held = HeldTransaction.holdIn(transactions, jdbc, () -> deleting(author));

        var insert = CompletableFuture.runAsync(() -> insert(member(1)));
        held.commitAfter(insert, () -> assertThat(insert).isNotDone());

        assertRefusedLater(insert);
    }

    @Test
    void shouldOrderALeaveAndAMessageOfTheSameMember() throws Exception {
        Runnable leave =
                () -> jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, author);

        var inserting = HeldTransaction.holdIn(transactions, jdbc, () -> insert(member(1)));
        var waiting = CompletableFuture.runAsync(leave);
        inserting.commitAfter(waiting, () -> assertThat(waiting).isNotDone());
        waiting.join();
        assertThat(count("author_account_id", author)).isOne();

        addToTeam(place, team, author);
        var leaving = HeldTransaction.holdIn(transactions, jdbc, leave);
        var insert = CompletableFuture.runAsync(() -> insert(member(2)));
        leaving.commitAfter(insert, () -> assertThat(insert).isNotDone());
        assertRefusedLater(insert);
    }

    @Test
    void shouldOrderATeamRemovalAndAMessageToThatTeam() throws Exception {
        var inserting = HeldTransaction.holdIn(transactions, jdbc, () -> insert(member(1)));
        var removal = CompletableFuture.runAsync(() -> remove(team));
        inserting.commitAfter(removal, () -> assertThat(removal).isNotDone());
        removal.join();
        assertThat(count("thread_id", thread)).isOne();

        UUID standing = team(place, author);
        UUID standingThread = thread(place, standing, teamReview(place, standing));
        var removing = HeldTransaction.holdIn(transactions, jdbc, () -> remove(standing));
        var insert = CompletableFuture.runAsync(
                () -> insert(with(with(member(1), "team_id", standing), "thread_id", standingThread)));
        removing.commitAfter(insert, () -> assertThat(insert).isNotDone());
        assertRefusedLater(insert);
    }

    @Test
    void shouldEmptyEveryMessageOfAnErasedMemberAndKeepEachPosition() {
        Place elsewhere = place();
        memberships.createMembership(elsewhere.workspace(), author, WorkspaceRole.MEMBER);
        UUID theirTeam = team(elsewhere, author);
        UUID theirThread = thread(elsewhere, theirTeam, teamReview(elsewhere, theirTeam));
        UUID here = insert(with(member(1), "body", "We keep the cups"));
        var abroad = with(with(member(1), "workspace_id", elsewhere.id()), "team_id", theirTeam);
        UUID there = insert(with(with(abroad, "thread_id", theirThread), "body", "We keep the cups too"));
        long classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        UUID theirs = insert(with(with(member(2), "author_account_id", classmate), "body", "I agree with the cups"));
        var before = Map.of(here, row(here), there, row(there));
        var untouched = row(theirs);

        personData.eraseForAccount(author);

        before.forEach((message, earlier) -> {
            var after = row(message);
            assertThat(after.get("author_account_id")).isNull();
            assertThat(after.get("body")).isNull();
            assertThat(after.get("redacted_at")).isNotNull();
            for (String column : new String[] {"author_account_id", "body", "redacted_at"}) {
                after.remove(column);
                earlier.remove(column);
            }
            assertThat(after).isEqualTo(earlier);
        });
        // Nothing that the message or its thread still holds names the member or repeats their words.
        assertThat(jdbc.queryForList(
                        "SELECT (to_jsonb(m) || to_jsonb(t) - 'id' - 'workspace_id' - 'seq' - 'last_seq')::text"
                                + " FROM team_message m JOIN team_thread t ON t.id = m.thread_id WHERE m.id IN (?, ?)",
                        String.class,
                        here,
                        there))
                .hasSize(2)
                .allSatisfy(text -> assertThat(text).doesNotContain("cups", "author_account_id\": " + author));
        assertThat(row(theirs)).isEqualTo(untouched);
    }

    @Test
    void shouldChangeNothingWhenTheErasureRunsAgain() {
        UUID message = insert(member(1));
        transactions.executeWithoutResult(status -> messages.redactMessagesOfAuthor(author));
        var once = row(message);

        transactions.executeWithoutResult(status -> messages.redactMessagesOfAuthor(author));

        assertThat(row(message)).isEqualTo(once);
    }

    @Test
    void shouldEmptyAMessageWhenItsAccountRowGoes() {
        UUID message = insert(member(1));
        var before = row(message);
        // The membership restricts the account row; its end removes the team membership with it.
        jdbc.update("DELETE FROM membership WHERE workspace_id = ? AND account_id = ?", place.id(), author);

        assertThat(jdbc.update("DELETE FROM account WHERE id = ?", author)).isOne();

        var after = row(message);
        assertThat(after.get("author_account_id")).isNull();
        assertThat(after.get("body")).isNull();
        assertThat(after.get("redacted_at")).isNotNull();
        for (String column : new String[] {"author_account_id", "body", "redacted_at"}) {
            after.remove(column);
            before.remove(column);
        }
        assertThat(after).isEqualTo(before);
    }

    @Test
    void shouldRefuseEveryOtherChangeOfAMemberMessage() {
        UUID message = insert(member(1));
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherThread = thread(place, team, teamReview(place, team));
        String tombstone = "author_account_id = NULL, body = NULL, redacted_at = now()";
        for (String change : new String[] {
            "body = 'Edited'",
            "author_account_id = " + classmate,
            "author_account_id = NULL",
            "seq = 2",
            "redacted_at = now()",
            tombstone + ", seq = 2",
            tombstone + ", created_at = created_at - interval '1 day'",
            tombstone + ", thread_id = '" + otherThread + "'",
            tombstone + ", kind = 'ANSWER', request_id = gen_random_uuid(), status = 'COMPOSED'"
        }) {
            assertRefused(() -> set(message, change));
        }

        set(message, tombstone);

        for (String change : new String[] {
            "body = 'Back', author_account_id = " + classmate + ", redacted_at = NULL",
            "redacted_at = redacted_at + interval '1 second'",
            "redacted_at = redacted_at"
        }) {
            assertRefused(() -> set(message, change));
        }
    }

    @Test
    void shouldRefuseEveryChangeOfAMentorMessageButItsRedaction() {
        UUID message = insert(composed("ANSWER", 1));

        for (String change : new String[] {"body = 'Edited'", "seq = 2", "redacted_at = now()"}) {
            assertRefused(() -> set(message, change));
            assertRefused(() -> marked(() -> set(message, change)));
        }
        assertRefused(() -> marked(() ->
                set(message, "body = NULL, body_digest = NULL, redacted_at = now(), request_id = gen_random_uuid()")));
    }

    @Test
    void shouldRefuseARedactionOfAMentorMessageWithoutTheFunctionsMark() {
        UUID message = insert(composed("ANSWER", 1));
        var before = row(message);

        assertRefused(() -> set(message, "body = NULL, body_digest = NULL, redacted_at = now()"));

        assertThat(row(message)).isEqualTo(before);
    }

    @Test
    void shouldRedactAMarkedMentorMessageAndKeepItsProblemIds() {
        var feedback = with(withChoice(composed("REVIEW_FEEDBACK", 1)), "draft_note", "note");
        UUID message = insert(with(feedback, "revisits", "[]"));
        String redaction = "body = NULL, body_digest = NULL, draft_note = NULL, revisits = NULL, redacted_at = now()";
        // A redacted row keeps no choice.
        assertRefused(() -> marked(() -> set(message, redaction)));

        marked(() -> set(message, redaction + ", choice = NULL"));

        assertThat(row(message))
                .containsEntry("body", null)
                .containsEntry("choice", null)
                .containsEntry("choice_problem_id", feedback.get("choice_problem_id"))
                .containsEntry("choice_practice_id", feedback.get("choice_practice_id"))
                .containsEntry("choice_problem_identity", feedback.get("choice_problem_identity"));
    }

    @Test
    void shouldDeleteTheDiscussionsOfADeletedTeamOnly() {
        insert(member(1));
        insert(composed("ANSWER", 2));
        UUID otherTeam = team(place, author);
        UUID otherThread = thread(place, otherTeam, teamReview(place, otherTeam));
        insert(with(with(member(1), "team_id", otherTeam), "thread_id", otherThread));

        jdbc.update("DELETE FROM project_team WHERE id = ?", team);

        assertThat(threads(team)).isZero();
        assertThat(count("team_id", team)).isZero();
        assertThat(count("team_id", otherTeam)).isOne();
    }

    @Test
    void shouldDeleteTheDiscussionsOfAPurgedWorkspace() {
        insert(member(1));
        insert(composed("ANSWER", 2));

        lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug());

        assertThat(threads(team)).isZero();
        assertThat(count("team_id", team)).isZero();
    }

    @Test
    void shouldDeleteAThreadAndItsMessagesWithItsReview() {
        UUID review = teamReview(place, team);
        UUID gone = thread(place, team, review);
        insert(with(member(1), "thread_id", gone));
        insert(with(composed("ANSWER", 2), "thread_id", gone));
        insert(member(1));

        jdbc.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("thread_id", gone)).isZero();
        assertThat(threads(team)).isOne();
        assertThat(count("thread_id", thread)).isOne();
    }

    private Place place() {
        var scenario = data.scenario();
        var result = data.result(scenario, ResultOutcome.DOES_NOT_APPLY, Instant.now());
        return new Place(scenario, result.getReviewId());
    }

    private long account(Place in, Account.Status status) {
        long id = Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
        memberships.createMembership(in.workspace(), id, WorkspaceRole.MEMBER);
        return id;
    }

    private UUID team(Place in, long member) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                id,
                in.id(),
                "Cups " + sources.incrementAndGet());
        addToTeam(in, id, member);
        return id;
    }

    private void addToTeam(Place in, UUID teamId, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                in.id(),
                teamId,
                account);
    }

    private UUID teamReview(Place in, UUID teamId) {
        return review(in, "TEAM", teamId, "SUBMITTED_VERSION");
    }

    /** A copy of the place's review with this audience, on an item of its own. */
    private UUID review(Place in, @Nullable String audience, @Nullable UUID teamId, @Nullable String versionKind) {
        UUID id = UUID.randomUUID();
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board', ?) RETURNING id",
                Long.class,
                in.id(),
                sources.incrementAndGet()));
        copyReview(in, in.baseReview(), id, item, audience, teamId, versionKind);
        return id;
    }

    private void copyReview(
            Place in,
            UUID base,
            UUID id,
            long item,
            @Nullable String audience,
            @Nullable UUID teamId,
            @Nullable String versionKind) {
        jdbc.update(
                """
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'audience', ?::text, 'audience_team_id', ?::text, 'version_kind', ?::text))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """,
                id.toString(),
                item,
                audience,
                teamId == null ? null : teamId.toString(),
                versionKind,
                base,
                in.id());
    }

    /**
     * A problem of a team result on a submitted version of the team's item, as a team review will seal it: a copy of a
     * personal result with its review and problem, without a person, linked to the team.
     */
    private Chosen teamProblem(Place in, UUID teamId, long member) {
        long teamItem = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.repository', now()) RETURNING id",
                Long.class,
                in.id(),
                teamId));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                version,
                in.id(),
                teamItem,
                member);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.repository', ?) RETURNING id",
                Long.class,
                in.id(),
                teamItem));
        var base = data.result(
                data.onOtherWork(in.scenario()),
                ResultOutcome.NOT_MET,
                Instant.now(),
                Instant.now(),
                version.toString());
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        UUID problem = UUID.randomUUID();
        copyReview(in, base.getReviewId(), review, item, "TEAM", teamId, "SUBMITTED_VERSION");
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ?
                """, review.toString(), base.getReviewId());
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id = ?
                """, review.toString(), item, base.getReviewId());
        // A result that was not met needs its problem when the transaction commits.
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                      'id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint, 'person_account_id', NULL,
                      'ended_at', r.recorded_at, 'end_reason', 'REPLACED'))).*
                    FROM result r WHERE r.id = ?
                    """, result.toString(), review.toString(), item, base.getId());
            jdbc.update("""
                    INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p) || jsonb_build_object(
                      'id', ?::text, 'result_id', ?::text, 'identity', ?::text))).*
                    FROM problem p WHERE p.result_id = ?
                    """, problem.toString(), result.toString(), IDENTITY, base.getId());
        });
        jdbc.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)", result, teamId, in.id());
        return new Chosen(problem, result, base.getPracticeId());
    }

    private UUID thread(Place in, UUID teamId, UUID review) {
        UUID id = UUID.randomUUID();
        insertThread(id, in, teamId, "REVIEW", review, 0);
        return id;
    }

    private void insertThread(UUID id, Place in, UUID teamId, String kind, @Nullable UUID review, long lastSeq) {
        jdbc.update(
                "INSERT INTO team_thread(id, workspace_id, team_id, kind, review_id, last_seq, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, now())",
                id,
                in.id(),
                teamId,
                kind,
                review,
                lastSeq);
    }

    private Map<String, @Nullable Object> message(String kind, int seq) {
        var row = new LinkedHashMap<String, @Nullable Object>();
        row.put("workspace_id", place.id());
        row.put("team_id", team);
        row.put("thread_id", thread);
        row.put("seq", seq);
        row.put("kind", kind);
        return row;
    }

    private Map<String, @Nullable Object> member(int seq) {
        return with(with(message("MEMBER", seq), "author_account_id", author), "body", "We keep it");
    }

    private Map<String, @Nullable Object> composed(String kind, int seq) {
        var row = with(message(kind, seq), "request_id", UUID.randomUUID());
        return with(with(with(row, "status", "COMPOSED"), "body", "Look at the label"), "body_digest", DIGEST);
    }

    /** The row with a choice for a new problem of the thread's team. */
    private Map<String, @Nullable Object> withChoice(Map<String, @Nullable Object> row) {
        return withChoice(row, teamProblem(place, team, author));
    }

    private static Map<String, @Nullable Object> withChoice(Map<String, @Nullable Object> row, Chosen problem) {
        var chosen = with(row, "choice_problem_id", problem.problem());
        chosen = with(with(chosen, "choice_practice_id", problem.practice()), "choice_problem_identity", IDENTITY);
        return with(chosen, "choice", TWO_OPTIONS);
    }

    private static Map<String, @Nullable Object> with(
            Map<String, @Nullable Object> row, String column, @Nullable Object value) {
        var changed = new LinkedHashMap<String, @Nullable Object>(row);
        changed.put(column, value);
        return changed;
    }

    /** Inserts the row with SQL; the text values of {@code choice}, {@code revisits} and times are cast. */
    private UUID insert(Map<String, @Nullable Object> row) {
        UUID id = UUID.randomUUID();
        var columns = new StringBuilder("id, created_at");
        var values = new StringBuilder("?, now()");
        var arguments = new ArrayList<@Nullable Object>();
        arguments.add(id);
        row.forEach((column, value) -> {
            if (value == null) return;
            columns.append(", ").append(column);
            values.append(
                    switch (column) {
                        case "choice", "revisits" -> ", ?::jsonb";
                        case "redacted_at" -> ", ?::timestamptz";
                        default -> ", ?";
                    });
            arguments.add(value);
        });
        jdbc.update("INSERT INTO team_message(" + columns + ") VALUES (" + values + ")", arguments.toArray());
        return id;
    }

    private void set(UUID message, String change) {
        jdbc.update("UPDATE team_message SET " + change + " WHERE id = ?", message);
    }

    /** Runs the write in a transaction that carries the redaction function's mark. */
    private void marked(Runnable write) {
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT set_config('hephaestus.team_redaction', 'on', true)", String.class);
            write.run();
        });
    }

    private void deleting(long account) {
        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", account);
    }

    private void remove(UUID teamId) {
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", teamId);
    }

    private Map<String, @Nullable Object> row(UUID message) {
        return jdbc.queryForMap("SELECT * FROM team_message WHERE id = ?", message);
    }

    private long threads(UUID teamId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_thread WHERE team_id = ?", Long.class, teamId));
    }

    private long count(String column, Object value) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_message WHERE " + column + " = ?", Long.class, value));
    }

    private static void assertRefused(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void assertRefusedLater(CompletableFuture<?> write) {
        assertThatThrownBy(write::join)
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }
}
