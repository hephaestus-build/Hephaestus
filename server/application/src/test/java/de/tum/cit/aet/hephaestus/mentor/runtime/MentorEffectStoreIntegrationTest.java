package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
 * deleter of its request or workspace removes it.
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

    /** The owner columns of a row. */
    private record Owner(@Nullable Long account, String kind) {}

    @Test
    void shouldRefuseASecondEffectWithTheSameOwnerAndKey() {
        long workspace = workspace();
        UUID request = slackRequest(workspace, member);
        String key = "request:" + request + ":terminal";
        effect(workspace, person(member), request, "ANSWER", "SLACK", key);
        String notice = "notice:" + member + ":7";
        effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", notice);

        refused(
                () -> effect(workspace, person(member), request, "TERMINAL_FAILURE", "SLACK", key),
                "uk_mentor_effect_key");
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
        UUID request = slackRequest(workspace, member);

        refused(
                () -> effect(workspace, person(member), request, "RETENTION_NOTICE", "SLACK", "n1"),
                "ck_mentor_effect_request");
        refused(() -> effect(workspace, person(member), null, "RECEIPT", "SLACK", "r1"), "ck_mentor_effect_request");
        refused(
                () -> effect(workspace, new Owner(member, "BOARD"), null, "RETENTION_NOTICE", "SLACK", "n2"),
                "ck_mentor_effect_personal");
        refused(
                () -> effect(
                        owner, workspace, new Owner(null, "PERSONAL"), member, null, "RETENTION_NOTICE", "SLACK", "n3"),
                "ck_mentor_effect_route_owner");
        refused(() -> effect(workspace, person(member), request, "TEXT", "SLACK", "t1"), "ck_mentor_effect_kind");
        UUID answer = effect(workspace, person(member), request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        refused(() -> settle(answer, "DELIVERED", null, null), "ck_mentor_effect_settlement");
        refused(() -> settle(answer, "REFUSED", "1700000000.000200", null), "ck_mentor_effect_settlement");
        refused(() -> settle(answer, "UNCONFIRMED", null, "STOPPED"), "ck_mentor_effect_settlement");
        assertThat(settle(answer, "DELIVERED", "1700000000.000200", null)).isOne();
    }

    /** A foreign key ignores row-level security, so the reference names its request's owner. */
    @Test
    void shouldRefuseAnEffectWhoseRequestBelongsToAnotherOwner() {
        long workspace = workspace();
        UUID personsRequest = slackRequest(workspace, member);

        crossesOwners(
                "a person's effect of another person's request",
                () -> effect(workspace, person(colleague), personsRequest, "ANSWER", "SLACK", "x1"));
    }

    /** Each predicate of the owner policy counts, for a read and for a write. */
    @Test
    void shouldShowAndWriteAnEffectOnlyForItsOwnersBinding() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID personal = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member);

        assertThat(visible(() -> owners.ofJob(member), personal))
                .as("the person")
                .isOne();
        assertThat(visible(() -> owners.ofJob(colleague), personal))
                .as("another person")
                .isZero();
        assertThat(visible(() -> owners.ofBoardJob(workspace, board), personal))
                .as("a board")
                .isZero();
        assertThatThrownBy(() -> as(
                        () -> owners.ofJob(colleague),
                        () -> effect(jdbc, workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "w1")))
                .as("a person writing another person's effect")
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    @Test
    void shouldDeleteARequestsEffectsWithItsRequest() {
        long workspace = workspace();
        UUID deleted = slackRequest(workspace, member);
        UUID kept = slackRequest(workspace, member);
        UUID receipt =
                effect(workspace, person(member), deleted, "RECEIPT", "SLACK", "request:" + deleted + ":receipt");
        UUID answer = effect(workspace, person(member), deleted, "ANSWER", "SLACK", "request:" + deleted + ":terminal");
        UUID keptAnswer = effect(workspace, person(member), kept, "ANSWER", "SLACK", "request:" + kept + ":terminal");
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");

        owner.update("DELETE FROM mentor_request WHERE id = ?", deleted);

        assertThat(List.of(count(receipt), count(answer)))
                .as("the deleted request's effects")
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

    /** A Slack disconnect erases the workspace's Slack effects, a notice too. The app's effects stay. */
    @Test
    void shouldEraseOnlyTheSlackEffectsOfTheDisconnectedWorkspace() {
        long workspace = workspace();
        long kept = workspace();
        UUID request = slackRequest(workspace, member);
        UUID receipt =
                effect(workspace, person(member), request, "RECEIPT", "SLACK", "request:" + request + ":receipt");
        UUID pointer =
                effect(workspace, person(member), request, "CONTINUATION", "APP", "request:" + request + ":terminal");
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID appNotice = effect(workspace, person(member), null, "RETENTION_NOTICE", "APP", "notice:" + member + ":9");
        UUID keptNotice = effect(kept, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":8");

        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.eraseSlackRows(workspace));

        assertThat(List.of(count(receipt), count(pointer), count(notice)))
                .as("the Slack effects")
                .containsOnly(0);
        assertThat(List.of(count(appNotice), count(keptNotice)))
                .as("the app's and another workspace's")
                .containsOnly(1);
    }

    /** A member's erasure deletes their effects. A colleague's effects stay. */
    @Test
    void shouldLetAMembersErasureDeleteTheirEffectsAndNoOneElses() {
        long workspace = workspace();
        UUID own = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID colleagues =
                effect(workspace, person(colleague), null, "RETENTION_NOTICE", "SLACK", "notice:" + colleague + ":7");

        as(() -> owners.ofJob(member), () -> jdbc.update("DELETE FROM mentor_effect"));

        assertThat(count(own)).as("the member's effect").isZero();
        assertThat(count(colleagues)).as("the colleague's effect").isOne();
    }

    /** A person-data request lists and erases the person's own effects. A colleague's effects stay. */
    @Test
    void shouldListAndEraseThePersonsEffectsOnly() {
        long workspace = workspace();
        UUID request = slackRequest(workspace, member);
        UUID answer = effect(workspace, person(member), request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        UUID colleaguesNotice =
                effect(workspace, person(colleague), null, "RETENTION_NOTICE", "SLACK", "notice:" + colleague + ":7");
        var store = effectStore();

        var selection = as(() -> owners.ofJob(member), () -> store.select(scope(member)));
        assertThat(selection.rows().stream().map(row -> row.columns().get("id")))
                .containsExactlyInAnyOrder(answer.toString(), notice.toString());
        assertThat(as(() -> owners.ofJob(member), () -> store.erase(selection, scope(member))))
                .isEqualTo(2L);

        assertThat(List.of(count(answer), count(notice)))
                .as("the person's effects")
                .containsOnly(0);
        assertThat(count(colleaguesNotice)).as("the colleague's effect").isOne();
    }

    /**
     * The export omits the account, which is the person, and the fingerprint of the route columns it holds.
     * A settled answer and a refused notice with no request each export as the row is stored, nulls included.
     */
    @Test
    void shouldExportEveryColumnOfAnEffectButTheAccountAndTheRouteFingerprint() {
        long workspace = workspace();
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
        var store = effectStore();
        var stored = new ArrayList<>(owner.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public'"
                        + " AND table_name = 'mentor_effect'",
                String.class));
        stored.removeAll(List.of("account_id", "route_fingerprint"));

        var records = as(
                () -> owners.ofJob(member),
                () -> PersonDataBundles.records(store, store.select(scope(member)), scope(member)));

        assertThat(records).hasSize(2);
        for (var record : records) {
            UUID id = UUID.fromString(record.path("id").asString());
            assertThat(Set.copyOf(record.propertyNames())).as("%s", id).containsExactlyInAnyOrderElementsOf(stored);
            assertThat(record).as("%s as stored", id).isEqualTo(storedForExport(() -> owners.ofJob(member), id));
        }
        assertThat(records.stream().map(record -> record.path("id").asString()))
                .containsExactlyInAnyOrder(answer.toString(), notice.toString());
    }

    /** The export of one person holds no colleague's effect. */
    @Test
    void shouldExportNoEffectOfAnotherPerson() {
        long workspace = workspace();
        UUID notice = effect(workspace, person(member), null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        effect(workspace, person(colleague), null, "RETENTION_NOTICE", "SLACK", "notice:" + colleague + ":7");
        var store = effectStore();

        var records = as(
                () -> owners.ofJob(member),
                () -> PersonDataBundles.records(store, store.select(scope(member)), scope(member)));

        assertThat(records.stream().map(record -> record.path("id").asString())).containsExactly(notice.toString());
    }

    /** An effect whose route names another person than its account is refused. */
    @Test
    void shouldRefuseAnEffectWhoseRouteNamesAnotherPerson() {
        long workspace = workspace();

        refused(
                () -> effect(owner, workspace, person(member), colleague, null, "RETENTION_NOTICE", "SLACK", "n1"),
                "ck_mentor_effect_route_owner");
    }

    /** The row as the given binding reads it, without the two columns that the export leaves out. */
    private JsonNode storedForExport(Runnable bind, UUID effect) {
        return as(
                bind,
                () -> mapper.readTree(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT (to_jsonb(t) - 'account_id' - 'route_fingerprint')::text FROM mentor_effect t"
                                + " WHERE id = ?",
                        String.class,
                        effect))));
    }

    /** A purge's every kind of effect: Slack and app effects and a notice. */
    private List<UUID> everyKind(long workspace) {
        UUID request = slackRequest(workspace, member);
        return List.of(
                effect(workspace, person(member), request, "RECEIPT", "SLACK", "request:" + request + ":receipt"),
                effect(workspace, person(member), request, "CONTINUATION", "APP", "request:" + request + ":terminal"),
                effect(
                        workspace,
                        person(member),
                        null,
                        "RETENTION_NOTICE",
                        "SLACK",
                        "notice:" + member + ":" + workspace));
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
                INSERT INTO mentor_effect(id, account_id, owner_kind, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'D1', ?, 'T1', 'D1', '1700000000.000100', 7, ?, 'U1', ?, 1, 1,
                    1, 'SLACK', now() + interval '1 hour', ?, now())
                """,
                effect,
                who.account(),
                who.kind(),
                workspace,
                request,
                request == null ? null : 1,
                key,
                kind,
                transport,
                transport,
                routeAccount,
                "f".repeat(64),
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
        UUID source = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, owner_kind)
                VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE', 'PERSONAL')
                """, source, account, workspace, UUID.randomUUID().toString());
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind)
                VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'provider-event:1', 0, 'PERSONAL')
                """, request, account, source);
        return request;
    }

    private Owner person(long account) {
        return new Owner(account, "PERSONAL");
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-effect-" + UUID.randomUUID()))
                .getId());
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
