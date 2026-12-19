package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** Which sources of a team message the database admits, how a source changes, and how it goes (ADR 0165). */
class TeamMessageSourceStorageIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TeamPlaceRepository store;

    @Autowired
    private TeamStorageData guidance;

    @Test
    void shouldAdmitEachKindOfSourceOfTheMessagesTeam() {
        var targets = targets(place, team, author, 1);
        UUID message = insert(composed("ANSWER", 2));

        rest(message, targets);

        assertThat(sources(message)).isEqualTo(targets.size());
    }

    @Test
    void shouldRefuseASourceOnAMemberOrRedactedMessageOrUnderAnotherTeamOrWorkspace() {
        UUID question = insert(member(1));
        UUID redacted = insert(composed("ANSWER", 2));
        redact(redacted);
        UUID answer = insert(composed("ANSWER", 3));
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        Place elsewhere = place();

        assertSourceRefused(source(question, 0, "MESSAGE", answer));
        assertSourceRefused(source(redacted, 0, "MESSAGE", question));
        assertSourceRefused(with(source(answer, 0, "MESSAGE", question), "team_id", otherTeam));
        assertSourceRefused(with(source(answer, 0, "MESSAGE", question), "workspace_id", elsewhere.id()));
        insertSource(source(answer, 0, "MESSAGE", question));
    }

    @Test
    void shouldRefuseASourceOnFeedbackThatWasNotComposed() {
        UUID question = insert(member(1));
        var feedback = with(composed("REVIEW_FEEDBACK", 2), "status", "NOT_COMPOSED");
        UUID message = insert(with(with(feedback, "body", null), "body_digest", null));

        assertSourceRefused(source(message, 0, "MESSAGE", question));
    }

    @Test
    void shouldKeepOneSourceAtAPositionAndNameItsTargetByTheCanonicalId() {
        UUID question = UUID.fromString("0000abcd-0000-4000-8000-00000000abcd");
        UUID answer = insert(composed("ANSWER", 2));
        jdbc.update(
                "INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, author_account_id, body,"
                        + " created_at) VALUES (?, ?, ?, ?, 1, 'MEMBER', ?, 'We keep it', now())",
                question,
                place.id(),
                team,
                thread,
                author);

        for (String spelling : new String[] {
            question.toString().toUpperCase(Locale.ROOT),
            "{" + question + "}",
            question.toString().replace("-", ""),
            " " + question,
            "17"
        }) {
            assertSourceRefused(source(answer, 0, "MESSAGE", spelling));
        }
        assertSourceRefused(source(answer, -1, "MESSAGE", question));
        insertSource(source(answer, 0, "MESSAGE", question));
        assertSourceRefused(source(answer, 0, "MESSAGE", question));
    }

    @Test
    void shouldRefuseAKindWithoutItsOwnRule() {
        UUID question = insert(member(1));
        UUID answer = insert(composed("ANSWER", 2));

        for (String kind : new String[] {"SUMMARY", "ADVICE", "HANDOFF", "TOPIC"}) {
            assertSourceRefused(source(answer, 0, kind, question));
        }
    }

    @Test
    void shouldKeepAnchorsOnCitedResultsOnly() {
        var seen = teamProblem(place, team, author);
        UUID answer = insert(composed("ANSWER", 1));
        var result = anchored(with(source(answer, 0, "RESULT", seen.result()), "cited", true));
        var version = source(answer, 1, "VERSION", seen.version());

        assertRefused(() -> rest(with(result, "anchor_element_id", null), version));
        assertRefused(() -> rest(with(result, "anchor_snapshot_id", null), version));
        assertRefused(() -> rest(with(result, "cited", false), version));
        assertRefused(() -> rest(anchored(with(source(answer, 0, "PROBLEM", seen.problem()), "cited", true)), version));
        rest(result, version);
    }

    @Test
    void shouldRefuseATargetThatIsMissingOrBelongsToAnotherTeam() {
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherTeam = team(place, classmate);
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        UUID theirTeam = team(elsewhere, stranger);
        var theirOwn = targets(place, otherTeam, classmate, 1);
        var foreign = targets(elsewhere, theirTeam, stranger, 1);
        UUID answer = insert(composed("ANSWER", 2));

        for (String kind : theirOwn.keySet()) {
            for (UUID refused : new UUID[] {UUID.randomUUID(), theirOwn.get(kind), foreign.get(kind)}) {
                assertSourceRefused(source(answer, 0, kind, Objects.requireNonNull(refused)));
            }
        }
        UUID gone = insert(composed("ANSWER", 3));
        redact(gone);
        assertSourceRefused(source(answer, 0, "MESSAGE", gone));
    }

    /**
     * The writer's check before a post and the admission at the source's insert apply one rule: for each kind, a target
     * that stands, one of another team or workspace, and one that ended or lost its content.
     */
    @Test
    void shouldStandInTheWritersCheckExactlyWhereTheDatabaseAdmitsTheSource() {
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherTeam = team(place, classmate);
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        UUID theirTeam = team(elsewhere, stranger);
        var cases = new ArrayList<Map.Entry<String, UUID>>();
        for (var targets : List.of(
                targets(place, team, author, 1),
                targets(place, otherTeam, classmate, 1),
                targets(elsewhere, theirTeam, stranger, 1))) {
            cases.addAll(targets.entrySet());
        }
        var ended = teamProblem(place, team, author);
        end(ended.version(), "state = 'WITHDRAWN', title = NULL");
        cases.add(Map.entry("VERSION", ended.version()));
        UUID redacted = insert(composed("ANSWER", 2));
        redact(redacted);
        cases.add(Map.entry("MESSAGE", redacted));
        var seen = teamProblem(place, team, author);
        UUID advice = guidance.advice(place.workspace(), team, seen.practice());
        UUID replaced = guidance.revision(place.workspace(), team, advice);
        UUID emptied = guidance.revision(place.workspace(), team, advice);
        jdbc.update("UPDATE team_advice_revision SET text = NULL, stale_at = now() WHERE id = ?", emptied);
        UUID theirAdvice = guidance.advice(place.workspace(), otherTeam, seen.practice());
        cases.add(Map.entry("ADVICE", replaced));
        cases.add(Map.entry("ADVICE", emptied));
        cases.add(Map.entry("ADVICE", guidance.revision(place.workspace(), otherTeam, theirAdvice)));
        cases.add(Map.entry("ADVICE", UUID.randomUUID()));
        UUID answer = insert(composed("ANSWER", 3));

        var answers = new ArrayList<Boolean>();
        for (var target : cases) {
            boolean stands = store.findNotStanding(
                            place.id(),
                            team,
                            "[{\"kind\": \"%s\", \"refId\": \"%s\"}]".formatted(target.getKey(), target.getValue()))
                    .isEmpty();
            assertThat(stands).as("%s %s", target.getKey(), target.getValue()).isEqualTo(admitted(answer, target));
            answers.add(stands);
        }
        assertThat(answers).contains(true, false);
        // A kind without a rule is a defect, not a source that went: the check leaves it to the insert, which fails.
        assertThat(store.findNotStanding(
                        place.id(), team, "[{\"kind\": \"SUMMARY\", \"refId\": \"%s\"}]".formatted(redacted)))
                .isEmpty();
    }

    /** Whether the database admits the source, which is then rolled back. Only the admission rule may refuse it. */
    private boolean admitted(UUID message, Map.Entry<String, UUID> target) {
        try {
            transactions.executeWithoutResult(status -> {
                insertSource(source(message, 0, target.getKey(), target.getValue()));
                status.setRollbackOnly();
            });
            return true;
        } catch (DataIntegrityViolationException refused) {
            assertThat(refused.getMostSpecificCause().getMessage()).contains("a source names a standing target");
            return false;
        }
    }

    @Test
    void shouldRefuseAVersionThatEndedOrExpired() {
        UUID answer = insert(composed("ANSWER", 1));
        for (String end : new String[] {
            "state = 'WITHDRAWN', title = NULL",
            "state = 'EXPIRED', title = NULL",
            "state = 'ERASED', title = NULL, submitted_by = NULL",
            // Still AVAILABLE: the job that ends it has not run.
            "expires_at = now() - interval '1 second'"
        }) {
            var seen = teamProblem(place, team, author);
            end(seen.version(), end);

            assertSourceRefused(source(answer, 0, "VERSION", seen.version()));
        }
    }

    @Test
    void shouldRefuseAResultThatNoTeamLinkNames() {
        var personal = data.result(data.onOtherWork(place.scenario()), ResultOutcome.NOT_MET, Instant.now());
        UUID problem = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM problem WHERE result_id = ?", UUID.class, personal.getId()));
        // A result of a team's review of a repository commit never gets a link, so it is refused in the same way.
        var unlinked = teamProblem(place, team, author);
        jdbc.update("DELETE FROM team_result WHERE result_id = ?", unlinked.result());
        UUID answer = insert(composed("ANSWER", 1));

        assertSourceRefused(source(answer, 0, "RESULT", personal.getId()));
        assertSourceRefused(source(answer, 0, "PROBLEM", problem));
        assertSourceRefused(source(answer, 0, "RESULT", unlinked.result()));
        assertSourceRefused(source(answer, 0, "PROBLEM", unlinked.problem()));
        for (UUID review : new UUID[] {
            personal.getReviewId(),
            review(place, "PERSONAL", null, "ITEM_REVISION"),
            review(place, "OPERATIONAL", null, "ITEM_REVISION")
        }) {
            assertSourceRefused(source(answer, 0, "REVIEW", review));
        }
    }

    @Test
    void shouldRequireTheSubmittedVersionBesideASourceThatRestsOnIt() {
        var seen = teamProblem(place, team, author);
        var other = teamProblem(place, team, author);
        UUID answer = insert(composed("ANSWER", 1));

        for (var resting : Map.of("RESULT", seen.result(), "PROBLEM", seen.problem(), "REVIEW", seen.review())
                .entrySet()) {
            var source = source(answer, 0, resting.getKey(), resting.getValue());
            assertRefused(() -> rest(source));
            assertRefused(() -> rest(source, source(answer, 1, "VERSION", other.version())));
        }
        rest(
                source(answer, 0, "RESULT", seen.result()),
                source(answer, 1, "PROBLEM", seen.problem()),
                source(answer, 2, "REVIEW", seen.review()),
                source(answer, 3, "VERSION", seen.version()));
    }

    @Test
    void shouldRefuseASourceThatRestsOnAnEndedVersionWhileItsResultsStand() {
        var seen = teamProblem(place, team, author);
        end(seen.version(), "state = 'WITHDRAWN', title = NULL");
        UUID answer = insert(composed("ANSWER", 1));

        for (var resting : Map.of("RESULT", seen.result(), "PROBLEM", seen.problem(), "REVIEW", seen.review())
                .entrySet()) {
            var source = source(answer, 0, resting.getKey(), resting.getValue());
            assertRefused(() -> rest(source));
            assertRefused(() -> rest(source, source(answer, 1, "VERSION", seen.version())));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM problem WHERE id = ?", Long.class, seen.problem()))
                .isOne();
    }

    @Test
    void shouldRefuseASourceWhoseVersionExpiredAfterItWasAddedAsASource() {
        int seq = 0;
        for (String kind : new String[] {"RESULT", "PROBLEM", "REVIEW"}) {
            var seen = teamProblem(place, team, author);
            var targets = Map.of("RESULT", seen.result(), "PROBLEM", seen.problem(), "REVIEW", seen.review());
            UUID message = insert(composed("ANSWER", ++seq));
            insertSource(source(message, 0, "VERSION", seen.version()));
            // Still AVAILABLE: the job that ends it has not run.
            end(seen.version(), "expires_at = now() - interval '1 second'");

            assertRefused(() -> rest(source(message, 1, kind, Objects.requireNonNull(targets.get(kind)))));
        }
    }

    @Test
    void shouldRefuseAReviewThatIsNotOfASubmittedVersion() {
        var seen = teamProblem(place, team, author);
        UUID answer = insert(composed("ANSWER", 1));
        var version = source(answer, 1, "VERSION", seen.version());
        UUID unnamed = changedReview(seen.review(), "{\"item_version\": null}");
        UUID revision = changedReview(seen.review(), "{\"version_kind\": \"ITEM_REVISION\"}");
        // A review of a commit label, of a team item or of a repository. A source erasure keeps such a review, so a
        // message that rested only on it would keep its content.
        UUID labelled = changedReview(
                seen.review(), "{\"version_kind\": \"REPOSITORY_COMMIT\", \"kind\": \"SCAN\", \"budget_usd\": 1}");
        long repository = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'scm.repository', ?) RETURNING id",
                Long.class,
                place.id(),
                System.nanoTime()));
        UUID commit = changedReview(labelled, "{\"item_id\": " + repository + "}");

        for (UUID refused : new UUID[] {unnamed, revision, labelled, commit}) {
            assertRefused(() -> rest(source(answer, 0, "REVIEW", refused)));
            assertRefused(() -> rest(source(answer, 0, "REVIEW", refused), version));
        }
        rest(source(answer, 0, "REVIEW", earlierReview(seen)), version);
    }

    @Test
    void shouldRequireTheProblemOfAChoiceAsASourceOfItsMessage() {
        var seen = teamProblem(place, team, author);
        var other = teamProblem(place, team, author);
        var feedback = withChoice(composed("REVIEW_FEEDBACK", 1), seen);

        assertRefused(() -> insertRow(feedback));
        assertRefused(() -> transactions.executeWithoutResult(
                status -> insertSource(source(insertRow(feedback), 0, "VERSION", seen.version()))));
        assertRefused(() -> transactions.executeWithoutResult(status -> {
            UUID message = insertRow(feedback);
            insertSource(source(message, 0, "PROBLEM", other.problem()));
            insertSource(source(message, 1, "VERSION", other.version()));
        }));
        UUID message = insert(feedback);

        assertThat(sources(message)).isEqualTo(2);
    }

    @Test
    void shouldChangeASourceOnlyByDroppingItsAnchor() {
        var seen = teamProblem(place, team, author);
        var other = teamProblem(place, team, author);
        UUID answer = insert(composed("ANSWER", 1));
        rest(
                anchored(with(source(answer, 0, "RESULT", seen.result()), "cited", true)),
                source(answer, 1, "VERSION", seen.version()));

        for (String change : new String[] {
            "ref_revision = '2'",
            "ref_at = ref_at + interval '1 second'",
            "cited = NOT cited",
            "ordinal = ordinal + 5",
            "anchor_element_id = 'moved', anchor_snapshot_id = anchor_snapshot_id"
        }) {
            assertRefused(
                    () -> jdbc.update("UPDATE team_message_source SET " + change + " WHERE message_id = ?", answer));
        }
        // The version beside a result must stay the one that the result read.
        assertRefused(() -> jdbc.update(
                "UPDATE team_message_source SET ref_id = ? WHERE message_id = ? AND kind = 'VERSION'",
                other.version().toString(),
                answer));
        jdbc.update(
                "UPDATE team_message_source SET anchor_snapshot_id = NULL, anchor_element_id = NULL"
                        + " WHERE message_id = ?",
                answer);

        assertThat(jdbc.queryForList(
                        "SELECT anchor_element_id FROM team_message_source WHERE message_id = ? ORDER BY ordinal",
                        String.class,
                        answer))
                .containsExactly(null, null);
    }

    @Test
    void shouldDeleteASourceOnlyWithItsMessage() {
        UUID message = insert(composed("ANSWER", 2));
        rest(message, targets(place, team, author, 1));

        assertRefused(() -> jdbc.update("DELETE FROM team_message_source WHERE message_id = ?", message));
        jdbc.update("DELETE FROM team_message WHERE id = ?", message);

        assertThat(sources(message)).isZero();
    }

    @Test
    void shouldDeleteTheSourcesOfADeletedTeamAndOfAPurgedWorkspace() {
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherTeam = team(place, classmate);
        UUID gone = insert(composed("ANSWER", 2));
        rest(gone, targets(place, team, author, 1));
        UUID theirThread = thread(place, otherTeam, teamReview(place, otherTeam));
        UUID theirs = insert(with(with(composed("ANSWER", 2), "team_id", otherTeam), "thread_id", theirThread));
        UUID theirQuestion = insert(with(
                with(with(member(1), "team_id", otherTeam), "thread_id", theirThread), "author_account_id", classmate));
        insertSource(with(source(theirs, 0, "MESSAGE", theirQuestion), "team_id", otherTeam));

        jdbc.update("DELETE FROM project_team WHERE id = ?", team);

        assertThat(sources(gone)).isZero();
        assertThat(sources(theirs)).isOne();

        lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug());

        assertThat(sources(theirs)).isZero();
    }

    @Test
    void shouldSkipTheCommitChecksOfAMessageThatGoesInTheSameTransaction() {
        var seen = teamProblem(place, team, author);
        UUID redacted = insert(composed("ANSWER", 1));
        UUID deleted = insert(composed("ANSWER", 2));

        transactions.executeWithoutResult(status -> {
            // Without the version, a standing message would be refused at commit.
            insertSource(source(redacted, 0, "RESULT", seen.result()));
            redact(redacted);
        });
        transactions.executeWithoutResult(status -> {
            insertSource(source(deleted, 0, "RESULT", seen.result()));
            insertRow(withChoice(composed("REVIEW_FEEDBACK", 3), seen));
            jdbc.update("DELETE FROM project_team WHERE id = ?", team);
        });

        assertThat(sources(deleted)).isZero();
        assertThat(count("team_id", team)).isZero();
    }

    @Test
    void shouldRefuseASourceThatWaitsForItsOwnMessageToBeRedacted() throws Exception {
        UUID question = insert(member(1));
        UUID answer = insert(composed("ANSWER", 2));
        var redacting = HeldTransaction.holdIn(transactions, jdbc, () -> redact(answer));

        var citing = CompletableFuture.runAsync(() -> insertSource(source(answer, 0, "MESSAGE", question)));
        redacting.commitAfter(citing, () -> assertThat(citing).isNotDone());

        assertRefusedLater(citing);
    }

    @Test
    void shouldRefuseASourceThatWaitsForItsTargetToEndOrGo() throws Exception {
        var seen = teamProblem(place, team, author);
        UUID question = insert(member(1));
        UUID earlier = earlierReview(seen);
        UUID answer = insert(composed("ANSWER", 2));

        assertWaitsAndIsRefused(
                () -> set(question, "author_account_id = NULL, body = NULL, redacted_at = now()"),
                source(answer, 0, "MESSAGE", question));
        // The version stays beside each source below, so the commit would accept it: only the wait can refuse it.
        assertWaitsAndIsRefused(
                () -> jdbc.update("DELETE FROM review WHERE id = ?", earlier),
                source(answer, 0, "VERSION", seen.version()),
                source(answer, 1, "REVIEW", earlier));
        // The problem goes with its result. Each source has its version beside it, so the commit would accept both.
        assertWaitsAndIsRefused(
                () -> jdbc.update("DELETE FROM result WHERE id = ?", seen.result()),
                source(answer, 0, "VERSION", seen.version()),
                source(answer, 1, "PROBLEM", seen.problem()));
        var next = teamProblem(place, team, author);
        assertWaitsAndIsRefused(
                () -> jdbc.update("DELETE FROM result WHERE id = ?", next.result()),
                source(answer, 0, "VERSION", next.version()),
                source(answer, 1, "RESULT", next.result()));
        assertWaitsAndIsRefused(
                () -> end(next.version(), "state = 'WITHDRAWN', title = NULL"),
                source(answer, 0, "VERSION", next.version()));
    }

    /** One standing target of each admitted kind that belongs to the team, with the versions that they rest on. */
    private Map<String, UUID> targets(Place in, UUID teamId, long member, int seq) {
        var seen = teamProblem(in, teamId, member);
        UUID discussion = thread(in, teamId, teamReview(in, teamId));
        var asked = with(with(member(seq), "workspace_id", in.id()), "team_id", teamId);
        UUID question = insert(with(with(asked, "thread_id", discussion), "author_account_id", member));
        var targets = new LinkedHashMap<String, UUID>();
        targets.put("VERSION", seen.version());
        targets.put("RESULT", seen.result());
        targets.put("PROBLEM", seen.problem());
        targets.put("REVIEW", seen.review());
        targets.put("MESSAGE", question);
        targets.put("DECISION", decision(in, teamId, member, seen));
        return targets;
    }

    private UUID decision(Place in, UUID teamId, long member, Chosen seen) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, version_id, practice_id,"
                        + " problem_identity, state, decided_by, decided_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?, now())",
                id,
                in.id(),
                teamId,
                id,
                seen.version(),
                seen.practice(),
                IDENTITY,
                member);
        return id;
    }

    /** The insert statement itself is refused. The rollback keeps the checks of a commit out of the answer. */
    private void assertSourceRefused(Map<String, @Nullable Object> row) {
        assertRefused(() -> transactions.executeWithoutResult(status -> {
            insertSource(row);
            status.setRollbackOnly();
        }));
    }

    @SafeVarargs
    private void assertWaitsAndIsRefused(Runnable change, Map<String, @Nullable Object>... sources) throws Exception {
        var changing = HeldTransaction.holdIn(transactions, jdbc, change);
        var citing = CompletableFuture.runAsync(() -> rest(sources));
        changing.commitAfter(citing, () -> assertThat(citing).isNotDone());
        assertRefusedLater(citing);
    }
}
