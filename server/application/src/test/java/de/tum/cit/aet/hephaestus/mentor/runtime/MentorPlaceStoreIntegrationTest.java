package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The store of a person's places and their messages: one place per person and coordinates, one message per place and
 * native id, one question and one answer per request, the owner policy, the owner keys, the workspace mount's read
 * guard, the workspace purge, the Slack disconnect, a request's delete and the person erasure. The test writes as
 * the bound owner so it can also try coordinates and references that the commit never writes.
 */
class MentorPlaceStoreIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AccountRepository accounts;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MentorWorkspaceCleanup cleanup;

    @Autowired
    private SlackDataEraser slackContent;

    @Autowired
    private MentorPlaces places;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    private final JdbcTemplate tableOwner = PostgreSQLTestContainer.ownerJdbc();

    @Test
    void shouldKeepOnePlacePerPersonAndCoordinates() {
        long owner = account();
        long other = account();
        long workspace = unusedWorkspace();
        appPlace(owner, null);
        appPlace(owner, workspace);
        slackPlace(owner, workspace, null);
        slackPlace(owner, workspace, "1700000000.000100");

        assertThatThrownBy(() -> appPlace(owner, null))
                .as("one personal place, although it has no workspace")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_place_coordinates");
        assertThatThrownBy(() -> appPlace(owner, workspace))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_place_coordinates");
        assertThatThrownBy(() -> slackPlace(owner, workspace, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_place_coordinates");
        appPlace(other, null);
        appPlace(owner, workspace + 1);
    }

    @Test
    void shouldRefuseCoordinatesThatDoNotFitThePlaceKind() {
        long owner = account();

        for (String coordinates : List.of(
                "'APP', NULL, 7, NULL, NULL",
                "'APP', NULL, NULL, 'D1', NULL",
                "'SLACK_DM', 1, NULL, 'D1', NULL",
                "'SLACK_DM', NULL, 7, 'D1', NULL",
                "'SLACK_DM', 1, 7, 'D1', '1.1'",
                "'SLACK_DM_THREAD', 1, 7, 'D1', NULL",
                "'SLACK_CHANNEL', 1, 7, 'C1', '1.1'")) {
            assertThatThrownBy(() -> as(owner, () -> jdbc.update("""
                            INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id,
                                thread_root, created_at)
                            VALUES (gen_random_uuid(), ?, %s, now())
                            """.formatted(coordinates), owner)))
                    .as(coordinates)
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_mentor_place_");
        }
    }

    @Test
    void shouldKeepOneMessagePerPlaceAndNativeIdAndOneQuestionAndOneAnswerPerRequest() {
        long owner = account();
        UUID place = appPlace(owner, null);
        UUID request = request(owner);
        UUID question = message(owner, place, "QUESTION", "event-1", request, null);
        message(owner, place, "ANSWER", "answer-1", request, null);

        assertThatThrownBy(() -> message(owner, place, "QUESTION", "event-1", request(owner), null))
                .as("a retried ask finds the first message")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_message_native");
        assertThatThrownBy(() -> message(owner, place, "ANSWER", "answer-2", request, null))
                .as("a request has at most one answer")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_message_request");
        assertThatThrownBy(() -> message(owner, place, "QUESTION", "event-2", request, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_message_request");
        assertThatThrownBy(() -> message(owner, place, "ANSWER", "answer-3", request(owner), question))
                .as("only a question is in a thread")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_message_parent");
        message(owner, place, "QUESTION", "event-3", request(owner), question);

        assertThat(as(owner, () -> texts(place)))
                .containsExactlyInAnyOrder("Words of event-1", "Words of answer-1", "Words of event-3");
    }

    @Test
    void shouldShowAForeignOwnerNoPlaceAndNoMessage() {
        long owner = account();
        long other = account();
        UUID place = appPlace(owner, null);
        message(owner, place, "QUESTION", "event-1", request(owner), null);

        as(other, () -> {
            assertThat(jdbc.queryForList("SELECT id FROM mentor_place WHERE id = ?", UUID.class, place))
                    .isEmpty();
            assertThat(texts(place)).isEmpty();
            assertThat(jdbc.update("UPDATE mentor_message SET text = 'changed' WHERE place_id = ?", place))
                    .isZero();
            assertThat(jdbc.update("DELETE FROM mentor_place WHERE id = ?", place))
                    .isZero();
            assertThat(places.personal(owner)).isEmpty();
            return true;
        });
        assertThat(jdbc.queryForList("SELECT id FROM mentor_place WHERE id = ?", UUID.class, place))
                .as("an unbound transaction reads nothing")
                .isEmpty();
        assertThat(as(owner, () -> places.personal(owner))).contains(place);
        assertThat(as(owner, () -> texts(place))).containsExactly("Words of event-1");
        // PostgreSQL reports a policy refusal as SQLState 42501; its message is on the cause, not on Spring's wrapper.
        assertThatThrownBy(() -> as(other, () -> insertPlace(owner, "'APP', NULL, NULL, NULL, NULL")))
                .as("the owner policy refuses a place of another account")
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    /**
     * A foreign key ignores row-level security, so each key names the account, the request key its owner kind, and a
     * parent key the place.
     */
    @Test
    void shouldRefuseAMessageThatPointsIntoAnotherAccountOrAnotherPlace() {
        long owner = account();
        long other = account();
        UUID ownPlace = appPlace(owner, null);
        UUID otherPlace = appPlace(other, null);
        UUID otherRequest = request(other);
        UUID ownWorkspacePlace = appPlace(owner, unusedWorkspace());
        UUID question = message(owner, ownPlace, "QUESTION", "event-1", request(owner), null);

        assertThatThrownBy(() -> message(owner, otherPlace, "QUESTION", "event-2", request(owner), null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_mentor_message_place");
        assertThatThrownBy(() -> message(owner, ownPlace, "QUESTION", "event-3", otherRequest, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_mentor_message_request");
        assertThatThrownBy(() -> message(owner, ownWorkspacePlace, "QUESTION", "event-4", request(owner), question))
                .as("a thread stays in its place")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_mentor_message_parent");
        assertThatThrownBy(() -> message(owner, ownPlace, "QUESTION", "event-5", teamRequest(owner), null))
                .as("a question that the person asked a project team keeps their account, but is the team's")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_mentor_message_request");
    }

    @Test
    void shouldFindTheWorkspacePlaceOnlyWhileThePersonIsAMemberOfTheWorkspace() {
        long owner = account();
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "place-" + UUID.randomUUID().toString().substring(0, 8)));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        memberships.createMembership(workspace, owner, WorkspaceRole.MEMBER);
        UUID mounted = appPlace(owner, workspaceId);
        UUID personal = appPlace(owner, null);
        message(owner, mounted, "QUESTION", "event-1", request(owner), null);

        assertThat(as(owner, () -> places.workspace(owner, workspaceId))).isEqualTo(new Hold.Held<>(mounted));

        memberships.leave(workspaceId, owner);

        assertThat(as(owner, () -> places.workspace(owner, workspaceId)))
                .as("a person who left loses the read under the workspace mount")
                .isEqualTo(Hold.missing());
        assertThat(as(owner, () -> places.personal(owner))).contains(personal);
        assertThat(as(owner, () -> texts(mounted)))
                .as("the rows stay the person's, for the export")
                .containsExactly("Words of event-1");
    }

    /** A workspace purge and a Slack disconnect or restore, which both run with no owner bound. */
    @ParameterizedTest
    @ValueSource(strings = {"purge", "slack-disconnect"})
    void shouldEraseEveryPersonsPlacesOfOnlyThatWorkspace(String path) {
        long first = account();
        long second = account();
        long purged = unusedWorkspace();
        UUID firstSlack = slackPlace(first, purged, null);
        UUID secondThread = slackPlace(second, purged, "1700000000.000100");
        UUID firstApp = appPlace(first, purged);
        UUID personal = appPlace(first, null);
        UUID keptSlack = slackPlace(first, purged - 1, null);
        message(first, firstSlack, "ANSWER", "answer-1", request(first), null);
        message(second, secondThread, "ANSWER", "answer-2", request(second), null);
        message(first, firstApp, "QUESTION", "event-1", request(first), null);
        message(first, personal, "QUESTION", "event-2", request(first), null);

        if (path.equals("purge")) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.deleteWorkspaceData(purged));
        } else {
            slackContent.eraseWorkspace(purged);
        }

        List<UUID> kept = path.equals("purge") ? List.of(personal, keptSlack) : List.of(firstApp, personal, keptSlack);
        assertThat(as(first, () -> ownPlaces(first))).containsExactlyInAnyOrderElementsOf(kept);
        assertThat(as(first, () -> texts(firstSlack))).isEmpty();
        assertThat(as(first, () -> texts(personal))).containsExactly("Words of event-2");
        assertThat(as(first, () -> texts(firstApp)))
                .containsExactlyElementsOf(path.equals("purge") ? List.<String>of() : List.of("Words of event-1"));
        assertThat(as(second, () -> ownPlaces(second))).isEmpty();
        assertThat(as(second, () -> texts(secondThread))).isEmpty();
    }

    @Test
    void shouldDeleteTheMessagesOfARequestWithTheRequest() {
        long owner = account();
        UUID place = appPlace(owner, null);
        UUID request = request(owner);
        UUID kept = request(owner);
        message(owner, place, "QUESTION", "event-1", request, null);
        message(owner, place, "ANSWER", "answer-1", request, null);
        message(owner, place, "QUESTION", "event-2", kept, null);

        as(owner, () -> jdbc.update("DELETE FROM mentor_request WHERE id = ?", request));

        assertThat(as(owner, () -> texts(place))).containsExactly("Words of event-2");
    }

    @Test
    void shouldLeaveNoPlaceAndNoMessageAfterThePersonErasure() {
        long owner = account();
        long other = account();
        UUID place = appPlace(owner, null);
        UUID mounted = appPlace(owner, unusedWorkspace());
        message(owner, place, "QUESTION", "event-1", request(owner), null);
        message(owner, mounted, "ANSWER", "answer-1", request(owner), null);
        UUID othersPlace = appPlace(other, null);
        message(other, othersPlace, "QUESTION", "event-1", request(other), null);

        ErasureFixtures.eraseAccount(
                TestErasure.of(beans).only("mentor_message", "mentor_place").build(), owner);

        assertThat(as(owner, () -> ownPlaces(owner))).isEmpty();
        assertThat(as(
                        owner,
                        () -> jdbc.queryForList(
                                "SELECT id FROM mentor_message WHERE account_id = ?", UUID.class, owner)))
                .isEmpty();
        assertThat(as(other, () -> texts(othersPlace))).containsExactly("Words of event-1");
    }

    private UUID appPlace(long account, @Nullable Long workspace) {
        return as(account, () -> insertPlace(account, "'APP', %s, NULL, NULL, NULL".formatted(workspace)));
    }

    private UUID slackPlace(long account, long workspace, @Nullable String threadRoot) {
        String kind = threadRoot == null ? "'SLACK_DM'" : "'SLACK_DM_THREAD'";
        String root = threadRoot == null ? "NULL" : "'" + threadRoot + "'";
        return as(account, () -> insertPlace(account, "%s, %d, 7, 'D1', %s".formatted(kind, workspace, root)));
    }

    /** Writes a place of {@code account} with the given kind and coordinates, as the bound owner. */
    private UUID insertPlace(long account, String coordinates) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id, thread_root,
                    created_at)
                VALUES (?, ?, %s, now())
                """.formatted(coordinates), id, account);
        return id;
    }

    /** Writes a message of {@code account}, as the bound owner. */
    private UUID message(long account, UUID place, String kind, String nativeId, UUID request, @Nullable UUID parent) {
        UUID id = UUID.randomUUID();
        as(
                account,
                () -> jdbc.update("""
                INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, parent_message_id,
                    text, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, now())
                """, id, account, place, kind, nativeId, request, parent, "Words of " + nativeId));
        return id;
    }

    /** One person's request on an app source, written through the row policy of the bound owner. */
    private UUID request(long account) {
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        as(account, () -> {
            jdbc.update("""
                    INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id, producer,
                        revision, state, transport)
                    VALUES (?, ?, 1, 'P1', ?, 'MENTOR', '1', 'LIVE', 'APP')
                    """, source, account, source.toString());
            return jdbc.update("""
                    INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                        audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                        scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref,
                        delivery_generation)
                    VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'P1', 1, 0, 0, 'PERSONAL', now(), now() + interval '1 hour',
                        '1', 'app-message:1', 0)
                    """, request, account, source);
        });
        return request;
    }

    /**
     * A question that the person asked in a project team's thread: it keeps their account, but the team owns it. The
     * table owner writes it, because a team's rows answer to the team's binding.
     */
    private UUID teamRequest(long account) {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "team-" + UUID.randomUUID().toString().substring(0, 8)));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        UUID team = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID review = MentorReviewFixture.reviewRow(tableOwner, workspaceId);
        tableOwner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Mentor', now())",
                team,
                workspaceId);
        tableOwner.update("""
                INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id, producer,
                    revision, state, transport, owner_kind, team_id, review_id)
                VALUES (?, ?, ?, 'T1', ?, 'MENTOR', '1', 'LIVE', 'APP', 'TEAM', ?, ?)
                """, source, account, workspaceId, source.toString(), team, review);
        tableOwner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, owner_kind, team_id,
                    workspace_id, review_id)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'T1', 1, 0, 0, 'PERSONAL', now(), now() + interval '1 hour', '1',
                    'app-message:1', 'TEAM', ?, ?, ?)
                """, request, account, source, team, workspaceId, review);
        return request;
    }

    private List<@Nullable String> texts(UUID place) {
        return jdbc.queryForList("SELECT text FROM mentor_message WHERE place_id = ?", String.class, place);
    }

    private List<@Nullable UUID> ownPlaces(long account) {
        return jdbc.queryForList("SELECT id FROM mentor_place WHERE account_id = ?", UUID.class, account);
    }

    private <T> T as(long account, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(new Account("Place owner")).getId());
    }

    private static long unusedWorkspace() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE - 1);
    }
}
