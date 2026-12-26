package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A mentor request answers a sealed review: it names its event and review instead of a source and route, records each
 * outcome as a code, and goes with its review. Only a team's review has no requester.
 */
class MentorReviewShapeIntegrationTest extends BaseIntegrationTest {
    private static final String DIGEST = "a".repeat(64);

    @Autowired
    private WorkspaceRepository workspaces;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long member = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);

    @Test
    void shouldNameTheRequestOfASealedReviewExactlyWhenTheEventOpenedIt() {
        long workspace = workspace();
        UUID review = review(workspace);
        UUID pending = event(workspace, review, member, "PERSONAL", null, "PENDING", null);
        UUID request = reviewRequest(workspace, review, pending, member, "PERSONAL", null);

        refused(
                () -> event(workspace, review(workspace), member, "PERSONAL", null, "OPENED", null),
                "ck_mentor_event_kind_shape");
        refused(
                () -> event(workspace, review(workspace), member, "PERSONAL", null, "PENDING", request),
                "ck_mentor_event_kind_shape");
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, pending);
        assertThat(owner.queryForObject("SELECT request_id FROM mentor_event WHERE id = ?", UUID.class, pending))
                .isEqualTo(request);

        UUID recorded = event(workspace, review(workspace), member, "PERSONAL", null, "RECORDED", null);
        owner.update("UPDATE mentor_event SET reason = 'TEAM_GONE' WHERE id = ?", recorded);
        refused(
                () -> owner.update("UPDATE mentor_event SET reason = 'GONE' WHERE id = ?", recorded),
                "ck_mentor_event_reason");
    }

    /** A team's sealed review and its request name no person, and every other event and request names one. */
    @Test
    void shouldLeaveOnlyATeamsSealedReviewWithoutARequester() {
        long workspace = workspace();
        UUID team = team(workspace);

        refused(
                () -> event(workspace, review(workspace), null, "PERSONAL", null, "PENDING", null),
                "ck_mentor_event_owner");
        refused(
                () -> event(workspace, review(workspace), member, "TEAM", team, "PENDING", null),
                "ck_mentor_event_owner");
        UUID named = review(workspace);
        UUID namedEvent = event(workspace, named, null, "TEAM", team, "PENDING", null);
        refused(() -> reviewRequest(workspace, named, namedEvent, member, "TEAM", team), "ck_mentor_request_owner");
        UUID teams = event(workspace, review(workspace), null, "TEAM", team, "PENDING", null);
        assertThat(count("mentor_event", teams)).isOne();

        UUID review = review(workspace);
        UUID event = event(workspace, review, null, "TEAM", team, "PENDING", null);
        refused(() -> reviewRequest(workspace, review, event, null, "PERSONAL", null), "ck_mentor_request_owner");
        assertThat(count("mentor_request", reviewRequest(workspace, review, event, null, "TEAM", team)))
                .isOne();
    }

    /** A message request keeps its source and route, a review request its event, review and workspace. */
    @Test
    void shouldKeepEachRequestKindToItsOwnColumns() {
        long workspace = workspace();
        UUID review = review(workspace);
        UUID event = event(workspace, review, member, "PERSONAL", null, "PENDING", null);
        UUID request = reviewRequest(workspace, review, event, member, "PERSONAL", null);
        assertThat(owner.queryForMap(
                        "SELECT kind, source_id, delivery_generation FROM mentor_request WHERE id = ?", request))
                .containsEntry("kind", "REVIEW")
                .containsEntry("source_id", null)
                .containsEntry("delivery_generation", 0L);

        UUID question = messageRequest(workspace);
        for (String change : List.of(
                "source_id = (SELECT source_id FROM mentor_request WHERE id = '" + question + "')",
                "workspace_id = NULL",
                "delivery_fence = 'STOPPED'",
                "audience_transport = 'APP'",
                "scope_authority = 'PERSONAL'",
                "event_id = NULL")) {
            refused(
                    () -> owner.update("UPDATE mentor_request SET " + change + " WHERE id = ?", request),
                    "ck_mentor_request_kind_shape");
        }
        refused(
                () -> owner.update("UPDATE mentor_request SET kind = 'SURVEY' WHERE id = ?", request),
                "ck_mentor_request_kind");

        for (String change :
                List.of("event_id = gen_random_uuid()", "work_outcome = 'WRITTEN'", "admitted_source_ref = NULL")) {
            refused(
                    () -> owner.update("UPDATE mentor_request SET " + change + " WHERE id = ?", question),
                    "ck_mentor_request_kind_shape");
        }
        // Both kinds keep a delivery generation, so the fence and a Stop read one type.
        for (UUID either : List.of(request, question)) {
            refused(
                    () -> owner.update("UPDATE mentor_request SET delivery_generation = NULL WHERE id = ?", either),
                    "delivery_generation");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"work_outcome", "advice_outcome", "contact_outcome", "post_outcome"})
    void shouldRecordEachOutcomeAsOneOfItsCodes(String column) {
        long workspace = workspace();
        UUID review = review(workspace);
        UUID request = reviewRequest(
                workspace,
                review,
                event(workspace, review, member, "PERSONAL", null, "PENDING", null),
                member,
                "PERSONAL",
                null);

        for (ReviewOutcome outcome : ReviewOutcome.values()) {
            owner.update("UPDATE mentor_request SET " + column + " = ? WHERE id = ?", outcome.name(), request);
        }
        refused(
                () -> owner.update("UPDATE mentor_request SET " + column + " = 'SAID' WHERE id = ?", request),
                "ck_mentor_request_" + column);
        owner.update("UPDATE mentor_request SET state = 'ANSWERED', end_reason = 'REVIEWED' WHERE id = ?", request);
        refused(
                () -> owner.update("UPDATE mentor_request SET end_reason = 'DONE' WHERE id = ?", request),
                "ck_mentor_request_end_reason");
    }

    /** The refusing step is one of its codes, and only a work outcome of CHECK_REFUSED carries one. */
    @Test
    void shouldStoreTheRefusingStepOnlyBesideACheckRefusedWork() {
        long workspace = workspace();
        UUID review = review(workspace);
        UUID request = reviewRequest(
                workspace,
                review,
                event(workspace, review, member, "PERSONAL", null, "PENDING", null),
                member,
                "PERSONAL",
                null);

        for (CheckRefusal step : CheckRefusal.values()) {
            owner.update(
                    "UPDATE mentor_request SET work_outcome = 'CHECK_REFUSED', work_refusal = ? WHERE id = ?",
                    step.name(),
                    request);
        }
        refused(
                () -> owner.update("UPDATE mentor_request SET work_refusal = 'SAID' WHERE id = ?", request),
                "ck_mentor_request_work_refusal");
        refused(
                () -> owner.update("UPDATE mentor_request SET work_outcome = 'SUBMITTED' WHERE id = ?", request),
                "ck_mentor_request_work_refusal_outcome");
        refused(
                () -> owner.update("UPDATE mentor_request SET work_outcome = NULL WHERE id = ?", request),
                "ck_mentor_request_work_refusal_outcome");
    }

    @Test
    void shouldOpenOneRequestPerReviewAndPerEvent() {
        long workspace = workspace();
        UUID review = review(workspace);
        UUID event = event(workspace, review, member, "PERSONAL", null, "PENDING", null);
        reviewRequest(workspace, review, event, member, "PERSONAL", null);

        refused(
                () -> reviewRequest(workspace, review(workspace), event, member, "PERSONAL", null),
                "uk_mentor_request_event");
        refused(
                () -> reviewRequest(workspace, review, UUID.randomUUID(), member, "PERSONAL", null),
                "uk_mentor_request_review");
        refused(
                () -> reviewRequest(workspace(), review, UUID.randomUUID(), member, "PERSONAL", null),
                "sfk_mentor_request_review");
    }

    /** A member's question in a team thread is a message request. It keeps the member and names the thread's review. */
    @Test
    void shouldKeepTheMemberAndTheReviewOnATeamQuestion() {
        long workspace = workspace();
        Question question = teamQuestion(workspace, team(workspace), review(workspace));
        UUID personal = messageRequest(workspace);
        UUID personalSource =
                owner.queryForObject("SELECT source_id FROM mentor_request WHERE id = ?", UUID.class, personal);

        refused(
                () -> owner.update("UPDATE mentor_request SET account_id = NULL WHERE id = ?", question.request()),
                "ck_mentor_request_kind_shape");
        refused(
                () -> owner.update("UPDATE mentor_request SET review_id = NULL WHERE id = ?", question.request()),
                "ck_mentor_request_kind_shape");
        refused(
                () -> owner.update("UPDATE mentor_source SET review_id = NULL WHERE id = ?", question.source()),
                "ck_mentor_source_review");
        refused(
                () -> owner.update("UPDATE mentor_request SET review_id = ? WHERE id = ?", review(workspace), personal),
                "ck_mentor_request_kind_shape");
        refused(
                () -> owner.update(
                        "UPDATE mentor_source SET review_id = ? WHERE id = ?", review(workspace), personalSource),
                "ck_mentor_source_review");
        refused(
                () -> owner.update(
                        "UPDATE mentor_source SET review_id = ? WHERE id = ?", review(workspace()), question.source()),
                "sfk_mentor_source_review");
    }

    /** Members ask any number of questions about one review, beside the review's own request. */
    @Test
    void shouldLetSeveralQuestionsNameOneReview() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID review = review(workspace);
        reviewRequest(
                workspace, review, event(workspace, review, null, "TEAM", team, "PENDING", null), null, "TEAM", team);

        teamQuestion(workspace, team, review);
        teamQuestion(workspace, team, review);

        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_request WHERE review_id = ?", Integer.class, review))
                .isEqualTo(3);
    }

    /** No row that names an asker outlives the review that the question was about. */
    @Test
    void shouldEraseAQuestionAndItsSourceWithTheReview() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID review = review(workspace);
        Question question = teamQuestion(workspace, team, review);
        UUID attempt = attempt(question.request(), member, "TEAM", team, workspace, 1);
        Question kept = teamQuestion(workspace, team, review(workspace));

        owner.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("mentor_source", question.source())).isZero();
        assertThat(count("mentor_request", question.request())).isZero();
        assertThat(count("mentor_attempt", attempt)).isZero();
        assertThat(count("mentor_source", kept.source())).isOne();
        assertThat(count("mentor_request", kept.request())).isOne();
    }

    /**
     * A review's purge or retention removes the request and its attempts for either owner. The event that opened the
     * request names it, and goes in the same delete.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PERSONAL", "TEAM"})
    void shouldEraseAReviewsRequestWithTheReview(String ownerKind) {
        long workspace = workspace();
        @Nullable UUID team = ownerKind.equals("TEAM") ? team(workspace) : null;
        @Nullable Long account = team == null ? member : null;
        UUID review = review(workspace);
        UUID kept = review(workspace);
        UUID opened = event(workspace, review, account, ownerKind, team, "PENDING", null);
        UUID request = reviewRequest(workspace, review, opened, account, ownerKind, team);
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, opened);
        UUID keptRequest = reviewRequest(
                workspace,
                kept,
                event(workspace, kept, account, ownerKind, team, "PENDING", null),
                account,
                ownerKind,
                team);
        UUID attempt = attempt(request, account, ownerKind, team, team == null ? null : workspace, 1);

        owner.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("mentor_request", request)).isZero();
        assertThat(count("mentor_event", opened)).isZero();
        assertThat(count("mentor_attempt", attempt)).isZero();
        assertThat(count("mentor_request", keptRequest)).isOne();
    }

    private void refused(Runnable write, String constraint) {
        assertThatThrownBy(write::run)
                .as("refused through %s", constraint)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    private UUID event(
            long workspace,
            UUID review,
            @Nullable Long account,
            String ownerKind,
            @Nullable UUID team,
            String disposition,
            @Nullable UUID request) {
        UUID event = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_event(id, account_id, kind, disposition, request_id, workspace_id, review_id,
                    job_id, admission_digest, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW_SEALED', ?, ?, ?, ?, ?, ?, now(), now(), ?, ?)
                """,
                event,
                account,
                disposition,
                request,
                workspace,
                review,
                UUID.randomUUID(),
                DIGEST,
                ownerKind,
                team);
        return event;
    }

    private UUID reviewRequest(
            long workspace, UUID review, UUID event, @Nullable Long account, String ownerKind, @Nullable UUID team) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', ?, ?)
                """, request, account, event, review, workspace, ownerKind, team);
        return request;
    }

    private record Question(UUID source, UUID request) {}

    /** A question that the member asked in the team's thread about the review. */
    private Question teamQuestion(long workspace, UUID team, UUID review) {
        UUID source = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id, producer,
                    revision, state, transport, owner_kind, team_id, review_id)
                VALUES (?, ?, ?, 'T1', ?, 'MENTOR', '1', 'LIVE', 'APP', 'TEAM', ?, ?)
                """, source, member, workspace, source.toString(), team, review);
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind, team_id, workspace_id, review_id)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'T1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour', '1',
                    'app-message:1', 0, 'TEAM', ?, ?, ?)
                """, request, member, source, team, workspace, review);
        return new Question(source, request);
    }

    private UUID messageRequest(long workspace) {
        UUID source = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state)
                VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', '1', 'LIVE')
                """, source, member, workspace, source.toString());
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation)
                VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour', '1',
                    'provider-event:1', 0)
                """, request, member, source);
        return request;
    }

    private UUID attempt(
            UUID request,
            @Nullable Long account,
            String ownerKind,
            @Nullable UUID team,
            @Nullable Long workspace,
            int version) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
                VALUES (?, ?, ?, ?, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), ?, ?, ?)
                """, attempt, account, request, version, ownerKind, team, workspace);
        return attempt;
    }

    private UUID review(long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind, audience)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, item, workspace);
        return review;
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-review-" + UUID.randomUUID()))
                .getId());
    }

    private UUID team(long workspace) {
        UUID team = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Team', now())",
                team,
                workspace);
        return team;
    }

    private int count(String table, UUID id) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id));
    }
}
