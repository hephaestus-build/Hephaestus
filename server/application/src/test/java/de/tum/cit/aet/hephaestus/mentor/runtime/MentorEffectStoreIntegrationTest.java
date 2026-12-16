package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The mentor's effects: one row per key and owner, as references only. Nothing writes them yet, so the table owner
 * writes them here. Each row names its request's owner, so no reference, delete or cascade crosses owners, and every
 * deleter of its request, team or workspace removes it.
 */
class MentorEffectStoreIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private MentorWorkspaceCleanup cleanup;

    @Autowired
    private MentorPersonDataCatalog catalog;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactions;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long member = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);

    private final long colleague = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);

    /** The owner columns of a row: a person's account, or a team with the member who asked. */
    private record Owner(
            @Nullable Long account, String kind, @Nullable UUID team) {}

    @Test
    void shouldRefuseASecondEffectWithTheSameOwnerAndKey() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID request = slackRequest(workspace, member);
        UUID teamRequest = teamRequest(workspace, team, member);
        String key = "request:" + request + ":terminal";
        String teamKey = "request:" + teamRequest + ":terminal";
        effect(workspace, person(member), request, "ANSWER", "SLACK", key);
        effect(workspace, teamOf(team, member), teamRequest, "ANSWER", "APP", teamKey);
        String notice = "notice:" + member + ":7";
        effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", notice);

        refused(
                () -> effect(workspace, person(member), request, "TERMINAL_FAILURE", "SLACK", key),
                "uk_mentor_effect_key");
        refused(
                () -> effect(workspace, teamOf(team, colleague), teamRequest, "ANSWER", "APP", teamKey),
                "uk_mentor_effect_team_key");
        refused(
                () -> effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", notice),
                "uk_mentor_effect_key");
        assertThat(count(effect(workspace, person(colleague), null, "RETENTION_NOTICE", "SLACK", notice)))
                .as("another person's notice of the same key")
                .isOne();
    }

    /** A notice that the mentor sends on its own has no request, and its person reads its kind back. */
    @Test
    void shouldKeepAnUnpromptedNoticeWithNoRequest() {
        long workspace = workspace();
        UUID request = slackRequest(workspace, member);
        UUID notice =
                effect(workspace, person(member), null, "UNPROMPTED_NOTICE", "SLACK", "unprompted:" + member + ":1");

        MentorEffect read = as(() -> owners.ofJob(member), () -> entityManager.find(MentorEffect.class, notice));

        assertThat(read.getKind()).isEqualTo(EffectKind.UNPROMPTED_NOTICE);
        assertThat(read.getRequestId()).isNull();
        assertThat(read.getAccountId()).isEqualTo(member);
        refused(
                () -> effect(workspace, person(member), request, "UNPROMPTED_NOTICE", "SLACK", "u1"),
                "ck_mentor_effect_request");
    }

    @Test
    void shouldRefuseASecondEffectOfTheSameOutboxAction() {
        long workspace = workspace();
        UUID request = slackRequest(workspace, member);
        UUID receipt =
                effect(workspace, person(member), request, "RECEIPT", "SLACK", "request:" + request + ":receipt");
        UUID answer = effect(workspace, person(member), request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        UUID action = UUID.randomUUID();
        owner.update("UPDATE mentor_effect SET action_id = ? WHERE id = ?", action, receipt);

        refused(
                () -> owner.update("UPDATE mentor_effect SET action_id = ? WHERE id = ?", action, answer),
                "uk_mentor_effect_action");
    }

    @Test
    void shouldAdmitOnlyAnEffectOfAConsistentShape() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID request = slackRequest(workspace, member);

        refused(
                () -> effect(workspace, person(member), request, "RETENTION_NOTICE", "SLACK", "n1"),
                "ck_mentor_effect_request");
        refused(() -> effect(workspace, person(member), null, "RECEIPT", "SLACK", "r1"), "ck_mentor_effect_request");
        refused(
                () -> effect(
                        owner,
                        workspace,
                        new Owner(null, "PERSONAL", null),
                        member,
                        null,
                        "RETENTION_NOTICE",
                        "SLACK",
                        "n2"),
                "ck_mentor_effect_route_owner");
        refused(
                () -> effect(workspace, new Owner(member, "PERSONAL", team), null, "RETENTION_NOTICE", "SLACK", "n3"),
                "ck_mentor_effect_team");
        refused(() -> effect(workspace, person(member), request, "TEXT", "SLACK", "t1"), "ck_mentor_effect_kind");
        UUID answer = effect(workspace, person(member), request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        refused(() -> settle(answer, "DELIVERED", null, null), "ck_mentor_effect_settlement");
        refused(() -> settle(answer, "REFUSED", "1700000000.000200", null), "ck_mentor_effect_settlement");
        refused(() -> settle(answer, "UNCONFIRMED", null, "STOPPED"), "ck_mentor_effect_settlement");
        assertThat(settle(answer, "DELIVERED", "1700000000.000200", null)).isOne();
    }

    /**
     * A foreign key ignores row-level security, so the reference names its request's owner. No team's effect names
     * another team's request or another workspace, and no person's effect names a team's or another person's request.
     */
    @Test
    void shouldRefuseAnEffectWhoseRequestBelongsToAnotherOwner() {
        long workspace = workspace();
        long elsewhere = workspace();
        UUID team = team(workspace);
        UUID otherTeam = team(workspace);
        UUID personsRequest = slackRequest(workspace, member);
        UUID teamsRequest = teamRequest(workspace, team, member);

        crossesOwners(
                "a person's effect of another person's request",
                () -> effect(workspace, person(colleague), personsRequest, "ANSWER", "SLACK", "x1"));
        crossesOwners(
                "a person's effect of a team request",
                () -> effect(workspace, person(member), teamsRequest, "ANSWER", "APP", "x2"));
        crossesOwners(
                "a team's effect of another team's request",
                () -> effect(workspace, teamOf(otherTeam, member), teamsRequest, "ANSWER", "APP", "x3"));
        crossesOwners(
                "a team's effect of a person's request",
                () -> effect(workspace, teamOf(team, member), personsRequest, "ANSWER", "SLACK", "x4"));
        crossesOwners(
                "a team's effect named in another workspace",
                () -> effect(elsewhere, teamOf(team, member), teamsRequest, "ANSWER", "APP", "x5"));
    }

    /** Each predicate of the owner and team policies counts, for a read and for a write. */
    @Test
    void shouldShowAndWriteAnEffectOnlyForItsOwnersBinding() {
        long workspace = workspace();
        long elsewhere = workspace();
        UUID team = team(workspace);
        UUID other = team(workspace);
        UUID personal = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member);
        UUID teams = teamEffect(workspace, team, member);

        assertThat(visible(() -> owners.ofJob(member), personal))
                .as("the person")
                .isOne();
        assertThat(visible(() -> owners.ofJob(colleague), personal))
                .as("another person")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(workspace, team), personal))
                .as("a team")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(workspace, team), teams))
                .as("the team")
                .isOne();
        assertThat(visible(() -> owners.ofJob(member), teams))
                .as("the member who asked")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(workspace, other), teams))
                .as("another team")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(elsewhere, team), teams))
                .as("another workspace")
                .isZero();
        assertThatThrownBy(() -> as(
                        () -> owners.ofJob(colleague),
                        () -> effect(jdbc, workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "w1")))
                .as("a person writing another person's effect")
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThatThrownBy(() ->
                        as(() -> owners.ofTeamJob(workspace, other), () -> teamEffect(jdbc, workspace, team, member)))
                .as("a team writing another team's effect")
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    @Test
    void shouldDeleteARequestsEffectsWithItsRequest() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID deleted = slackRequest(workspace, member);
        UUID kept = slackRequest(workspace, member);
        UUID teamsRequest = teamRequest(workspace, team, member);
        UUID receipt =
                effect(workspace, person(member), deleted, "RECEIPT", "SLACK", "request:" + deleted + ":receipt");
        UUID answer = effect(workspace, person(member), deleted, "ANSWER", "SLACK", "request:" + deleted + ":terminal");
        UUID keptAnswer = effect(workspace, person(member), kept, "ANSWER", "SLACK", "request:" + kept + ":terminal");
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID teamsAnswer = effect(workspace, teamOf(team, member), teamsRequest, "ANSWER", "APP", "t:" + teamsRequest);

        owner.update("DELETE FROM mentor_request WHERE id IN (?, ?)", deleted, teamsRequest);

        assertThat(List.of(count(receipt), count(answer), count(teamsAnswer)))
                .as("the deleted requests' effects")
                .containsOnly(0);
        assertThat(List.of(count(keptAnswer), count(notice)))
                .as("every other effect")
                .containsOnly(1);
    }

    @Test
    void shouldEraseEveryOwnersEffectsOfOnlyThePurgedWorkspace() {
        long purged = workspace();
        long kept = workspace();
        List<UUID> purgedEffects = everyKind(purged);
        List<UUID> keptEffects = everyKind(kept);

        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.deleteWorkspaceData(purged));

        assertThat(purgedEffects.stream().map(this::count))
                .as("the purged workspace")
                .containsOnly(0);
        assertThat(keptEffects.stream().map(this::count))
                .as("another workspace")
                .containsOnly(1);
    }

    /** A Slack disconnect erases the workspace's Slack effects, a notice too. A team's app effects stay. */
    @Test
    void shouldEraseOnlyTheSlackEffectsOfTheDisconnectedWorkspace() {
        long workspace = workspace();
        long kept = workspace();
        UUID team = team(workspace);
        UUID request = slackRequest(workspace, member);
        UUID receipt =
                effect(workspace, person(member), request, "RECEIPT", "SLACK", "request:" + request + ":receipt");
        UUID pointer =
                effect(workspace, person(member), request, "CONTINUATION", "APP", "request:" + request + ":terminal");
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID teamsAnswer = teamEffect(workspace, team, member);
        UUID keptNotice = effect(kept, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":8");

        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.eraseSlackRows(workspace));

        assertThat(List.of(count(receipt), count(pointer), count(notice)))
                .as("the Slack effects")
                .containsOnly(0);
        assertThat(List.of(count(teamsAnswer), count(keptNotice)))
                .as("the team's and another workspace's")
                .containsOnly(1);
    }

    @Test
    void shouldEraseATeamsEffectsWhenTheTeamIsDeleted() {
        long workspace = workspace();
        UUID deleted = team(workspace);
        UUID kept = team(workspace);
        UUID deletedEffect = teamEffect(workspace, deleted, member);
        UUID keptEffect = teamEffect(workspace, kept, member);
        UUID personal = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");

        owner.update("DELETE FROM project_team WHERE id = ?", deleted);

        assertThat(count(deletedEffect)).as("the deleted team's effect").isZero();
        assertThat(List.of(count(keptEffect), count(personal)))
                .as("every other effect")
                .containsOnly(1);
    }

    /**
     * A member's erasure deletes their effects, also those of the questions that they asked a team, which their
     * binding cannot read. A colleague's effects stay.
     */
    @Test
    void shouldLetAMembersErasureDeleteTheirEffectsAndNoOneElses() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID own = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID asked = teamEffect(workspace, team, member);
        UUID colleagues = teamEffect(workspace, team, colleague);

        as(() -> owners.ofJob(member), () -> jdbc.update("DELETE FROM mentor_effect"));

        assertThat(List.of(count(own), count(asked))).as("the member's effects").containsOnly(0);
        assertThat(count(colleagues)).as("the colleague's effect").isOne();
    }

    /**
     * A person-data request lists and erases the person's own effects and the effects of the questions that they
     * asked a team, which their binding cannot read. A colleague's effects, personal and team, stay.
     */
    @Test
    void shouldListAndEraseThePersonsEffectsAndTheirTeamQuestionsEffectsOnly() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID request = slackRequest(workspace, member);
        UUID answer = effect(workspace, person(member), request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID asked = teamEffect(workspace, team, member);
        UUID colleagues = teamEffect(workspace, team, colleague);
        UUID colleaguesNotice =
                effect(workspace, person(colleague), null, "RETENTION_NOTICE", "SLACK", "notice:" + colleague + ":7");
        var store = effectStore();

        var selection = as(() -> owners.ofJob(member), () -> store.select(scope(member)));
        assertThat(selection.rows().stream().map(row -> row.columns().get("id")))
                .containsExactlyInAnyOrder(answer.toString(), notice.toString(), asked.toString());
        assertThat(as(() -> owners.ofJob(member), () -> store.erase(selection, scope(member))))
                .isEqualTo(3L);

        assertThat(List.of(count(answer), count(notice), count(asked)))
                .as("the person's effects")
                .containsOnly(0);
        assertThat(List.of(count(colleagues), count(colleaguesNotice)))
                .as("every other effect")
                .containsOnly(1);
    }

    /**
     * The export holds every column of an effect but three: the account, which is the person; the route fingerprint, a
     * digest of the route columns that it holds; and the marker, a digest of the effect key. A request's effect with
     * every column set and settled, a refused notice with no request, and the effect of a question that the person
     * asked a team each export as the row is stored, nulls included.
     */
    @Test
    void shouldExportEveryColumnOfAnEffectButTheAccountTheMarkerAndTheRouteFingerprint() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID request = slackRequest(workspace, member);
        UUID answer = effect(workspace, person(member), request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        owner.update("""
                UPDATE mentor_effect SET audience_connection_id = 7, audience_thread_root = '1700000000.000050',
                    route_outbound_parent = '1700000000.000050', scope_workspace_id = ?, scope_workspace_generation = 2,
                    scope_binding_id = 7, scope_binding_generation = 3, scope_native_actor_id = 'U1', basis_id = ?,
                    action_id = ?
                WHERE id = ?
                """, workspace, UUID.randomUUID(), UUID.randomUUID(), answer);
        settle(answer, "DELIVERED", "1700000000.000200", null);
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        settle(notice, "REFUSED", null, "STOPPED");
        UUID asked = teamEffect(workspace, team, member);
        var store = effectStore();
        var stored = new ArrayList<>(owner.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public'"
                        + " AND table_name = 'mentor_effect'",
                String.class));
        stored.removeAll(List.of("account_id", "marker", "route_fingerprint"));

        var records = as(() -> owners.ofJob(member), () -> store.export(store.select(scope(member)), scope(member)));

        assertThat(records).hasSize(3);
        for (var record : records) {
            UUID id = UUID.fromString(record.path("id").asString());
            assertThat(Set.copyOf(record.propertyNames())).as("%s", id).containsExactlyInAnyOrderElementsOf(stored);
            Runnable bind = id.equals(asked) ? () -> owners.ofTeamJob(workspace, team) : () -> owners.ofJob(member);
            assertThat(record).as("%s as stored", id).isEqualTo(storedWithoutThree(bind, id));
        }
        assertThat(records.stream().map(record -> record.path("id").asString()))
                .containsExactlyInAnyOrder(answer.toString(), notice.toString(), asked.toString());
    }

    /** The export of one person holds neither a colleague's own effect nor the colleague's question to the same team. */
    @Test
    void shouldExportNoEffectOfAnotherPerson() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID asked = teamEffect(workspace, team, member);
        effect(workspace, person(colleague), null, "RETENTION_NOTICE", "SLACK", "notice:" + colleague + ":7");
        teamEffect(workspace, team, colleague);
        var store = effectStore();

        var records = as(() -> owners.ofJob(member), () -> store.export(store.select(scope(member)), scope(member)));

        assertThat(records.stream().map(record -> record.path("id").asString()))
                .containsExactlyInAnyOrder(notice.toString(), asked.toString());
    }

    /** A person's or a team's effect whose route names another person than its account is refused. */
    @Test
    void shouldRefuseAnEffectWhoseRouteNamesAnotherPerson() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID teamRequest = teamRequest(workspace, team, member);

        refused(
                () -> effect(owner, workspace, person(member), colleague, null, "RETENTION_NOTICE", "SLACK", "n1"),
                "ck_mentor_effect_route_owner");
        refused(
                () -> effect(owner, workspace, teamOf(team, member), colleague, teamRequest, "ANSWER", "APP", "t1"),
                "ck_mentor_effect_route_owner");
    }

    /** A team's effect names the member whose question it answers: one that names no person is refused. */
    @Test
    void shouldRefuseATeamEffectThatNamesNoPerson() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID teamRequest = teamRequest(workspace, team, member);

        refused(
                () -> effect(owner, workspace, teamOf(team, null), member, teamRequest, "RECEIPT", "APP", "r1"),
                "ck_mentor_effect_route_owner");
    }

    /** The row as the given binding reads it, without the three columns that the export leaves out. */
    private JsonNode storedWithoutThree(Runnable bind, UUID effect) {
        return as(
                bind,
                () -> mapper.readTree(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT (to_jsonb(t) - 'account_id' - 'marker' - 'route_fingerprint')::text FROM mentor_effect t"
                                + " WHERE id = ?",
                        String.class,
                        effect))));
    }

    /** A purge's every kind of effect: a person's Slack and app effects, a notice and a team's effects. */
    private List<UUID> everyKind(long workspace) {
        UUID team = team(workspace);
        UUID request = slackRequest(workspace, member);
        UUID teamRequest = teamRequest(workspace, team, member);
        return List.of(
                effect(workspace, person(member), request, "RECEIPT", "SLACK", "request:" + request + ":receipt"),
                effect(workspace, person(member), request, "CONTINUATION", "APP", "request:" + request + ":terminal"),
                effect(
                        workspace,
                        person(member),
                        null,
                        "RETENTION_NOTICE",
                        "SLACK",
                        "notice:" + member + ":" + workspace),
                effect(workspace, teamOf(team, member), teamRequest, "ANSWER", "APP", "t:" + teamRequest),
                effect(workspace, teamOf(team, member), teamRequest, "RECEIPT", "SLACK", "r:" + teamRequest));
    }

    private UUID teamEffect(long workspace, UUID team, long asker) {
        return teamEffect(owner, workspace, team, asker);
    }

    /** A team question asked by the member, with its answer in the team's thread. */
    private UUID teamEffect(JdbcTemplate as, long workspace, UUID team, long asker) {
        UUID request = teamRequest(workspace, team, asker);
        return effect(as, workspace, teamOf(team, asker), request, "ANSWER", "APP", "request:" + request + ":terminal");
    }

    private UUID effect(long workspace, Owner who, @Nullable UUID request, String kind, String transport, String key) {
        return effect(owner, workspace, who, request, kind, transport, key);
    }

    /** An effect routed to its own account, as the writer routes every effect to the person who asked. */
    private UUID effect(
            JdbcTemplate as,
            long workspace,
            Owner who,
            @Nullable UUID request,
            String kind,
            String transport,
            String key) {
        return effect(as, workspace, who, Objects.requireNonNull(who.account()), request, kind, transport, key);
    }

    private UUID effect(
            JdbcTemplate as,
            long workspace,
            Owner who,
            long routeAccount,
            @Nullable UUID request,
            String kind,
            String transport,
            String key) {
        UUID effect = UUID.randomUUID();
        as.update(
                """
                INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, marker, delivery_generation, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'D1', ?, 'T1', 'D1', '1700000000.000100', 7, ?, 'U1', ?, 1, 1,
                    1, 'SLACK', now() + interval '1 hour', ?, ?, now())
                """,
                effect,
                who.account(),
                who.kind(),
                who.team(),
                workspace,
                request,
                request == null ? null : 1,
                key,
                kind,
                transport,
                transport,
                routeAccount,
                "f".repeat(64),
                "m".repeat(64),
                request == null ? null : 0L);
        return effect;
    }

    private int settle(UUID effect, String outcome, @Nullable String providerRef, @Nullable String reason) {
        return owner.update("""
                UPDATE mentor_effect SET outcome = ?, outcome_provider_ref = ?, outcome_reason = ?, settled_at = now()
                WHERE id = ?
                """, outcome, providerRef, reason, effect);
    }

    /** A person's question on the workspace's Slack binding, and its request. */
    private UUID slackRequest(long workspace, long account) {
        UUID source = source(account, workspace, "SLACK", 7L, "PERSONAL", null, null);
        return request(account, source, "SLACK", "PERSONAL", null, null, null);
    }

    /** A member's question in the team's thread, and its request. */
    private UUID teamRequest(long workspace, UUID team, long asker) {
        UUID review = MentorReviewFixture.reviewRow(owner, workspace);
        UUID source = source(asker, workspace, "APP", null, "TEAM", team, review);
        return request(asker, source, "APP", "TEAM", team, workspace, review);
    }

    private UUID source(
            long account,
            long workspace,
            String transport,
            @Nullable Long binding,
            String ownerKind,
            @Nullable UUID team,
            @Nullable UUID review) {
        UUID source = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id, review_id)
                VALUES (?, ?, ?, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE', ?, ?, ?, ?)
                """,
                source,
                account,
                binding,
                workspace,
                UUID.randomUUID().toString(),
                transport,
                ownerKind,
                team,
                review);
        return source;
    }

    private UUID request(
            long account,
            UUID source,
            String transport,
            String ownerKind,
            @Nullable UUID team,
            @Nullable Long workspace,
            @Nullable UUID review) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind, team_id, workspace_id, review_id)
                VALUES (?, ?, ?, 1, 'OPEN', ?, 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'provider-event:1', 0, ?, ?, ?, ?)
                """, request, account, source, transport, ownerKind, team, workspace, review);
        return request;
    }

    private Owner person(long account) {
        return new Owner(account, "PERSONAL", null);
    }

    private Owner teamOf(UUID team, @Nullable Long asker) {
        return new Owner(asker, "TEAM", team);
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-effect-" + UUID.randomUUID()))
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

    private void refused(Runnable write, String constraint) {
        assertThatThrownBy(write::run)
                .as("refused through %s", constraint)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    private void crossesOwners(String row, Runnable write) {
        assertThatThrownBy(write::run)
                .as("%s refers to a request of another owner", row)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"sfk_mentor_effect_");
    }

    private int visible(Runnable bind, UUID effect) {
        return as(
                bind,
                () -> jdbc.queryForObject("SELECT count(*) FROM mentor_effect WHERE id = ?", Integer.class, effect));
    }

    private <T> T as(Runnable bind, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            bind.run();
            return work.get();
        }));
    }

    private PersonDataContributor effectStore() {
        return catalog.contributors().stream()
                .filter(store -> store.store().equals("mentor_effect"))
                .findFirst()
                .orElseThrow();
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }

    private int count(UUID effect) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM mentor_effect WHERE id = ?", Integer.class, effect));
    }
}
