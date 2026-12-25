package de.tum.cit.aet.hephaestus.reviews.growth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which growth points the database admits, how a point changes, and how it goes (4956-DESIGN rows G1 to G17). The rows
 * are written with SQL, because nothing writes them yet.
 */
class GrowthPointStorageIntegrationTest extends BaseIntegrationTest {

    private static final String PRACTICE = "software-engineering/say-how-to-verify";
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 23);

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
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private EntityManager entities;

    private ReviewIntegrationData.Scenario course;
    private long workspace;
    private long person;
    private long item;
    private String work;

    @BeforeEach
    void setUp() {
        course = data.scenario();
        workspace = id(course.workspace());
        person = Objects.requireNonNull(course.account().getId());
        item = Objects.requireNonNull(course.item().getId());
        work = digest("github.com/repositories/" + Unique.id() + "/pulls/7");
    }

    @Test
    void shouldAdmitAReviewPointOfAMemberOnAnItemOfItsWorkspace() {
        UUID id = insert(review());

        assertThat(row(id))
                .containsEntry("state", "ACTIVE")
                .containsEntry("revision", 1L)
                .containsEntry("work_ref", item)
                .containsEntry("canonical_item_key", work);
    }

    @Test
    void shouldRefuseASecondPointForOneMirroredChangeAndPractice() {
        insert(review());
        var mirror = data.inAnotherWorkspace(course);
        memberships.createMembership(mirror.workspace(), person, WorkspaceRole.MEMBER);

        assertRefused(() -> insert(review().with("workspace_id", id(mirror.workspace()))
                .with("work_ref", mirror.item().getId())));
        assertRefused(() -> insert(review().with("work_ref", null)));
    }

    @Test
    void shouldAdmitTheSameWorkUnderAnotherPracticeOrForAnotherPerson() {
        insert(review());
        var mirror = data.inAnotherWorkspace(course);

        insert(review().with("identity_key", "software-engineering/scope-the-change"));
        insert(review().with("workspace_id", id(mirror.workspace()))
                .with("account_id", mirror.account().getId())
                .with("work_ref", mirror.item().getId()));

        assertThat(count("canonical_item_key = '" + work + "'")).isEqualTo(3);
    }

    @Test
    void shouldRefuseAWorkReferenceOutsideTheWorkspace() {
        var other = data.inAnotherWorkspace(course);

        assertRefused(() -> insert(review().with("work_ref", other.item().getId())));
        assertRefused(() -> insert(review().with("work_ref", 999_999_999L)));
    }

    @Test
    void shouldRefuseAPointWithoutAnActiveMember() {
        long outsider = account(Account.Status.ACTIVE);
        long blocked = account(Account.Status.BLOCKED);
        memberships.createMembership(course.workspace(), blocked, WorkspaceRole.MEMBER);
        long departed = account(Account.Status.ACTIVE);
        memberships.createMembership(course.workspace(), departed, WorkspaceRole.MEMBER);
        memberships.leave(workspace, departed);

        assertRefused(() -> insert(review().with("account_id", outsider)));
        assertRefused(() -> insert(review().with("account_id", blocked)));
        assertRefused(() -> insert(review().with("account_id", departed)));
        assertRefused(() -> insert(review().with("account_id", 999_999_999L)));
    }

    @Test
    void shouldAdmitAnImportOnlyInThePersonalSpaceAndOnce() {
        long space = personalSpace(person);
        UUID origin = UUID.randomUUID();

        assertRefused(() -> insert(imported(workspace, origin)));
        UUID id = insert(imported(space, origin));
        assertRefused(() -> insert(imported(space, origin)));

        assertThat(row(id)).containsEntry("made_by", "IMPORT").containsEntry("origin_portable_id", origin);
    }

    @Test
    void shouldRefuseAPointWhoseFieldsDoNotFitWhatMadeIt() {
        long space = personalSpace(person);

        assertRefused(() -> insert(review().with("canonical_item_key", null)));
        assertRefused(() -> insert(review().with("comparability_class", null)));
        assertRefused(() -> insert(review().with("canonical_item_key", work.toUpperCase(Locale.ROOT))));
        assertRefused(() -> insert(review().with("canonical_item_key", "abc")));
        assertRefused(() -> insert(
                review().with("origin_instance_id", UUID.randomUUID()).with("origin_portable_id", UUID.randomUUID())));
        assertRefused(() -> insert(imported(space, UUID.randomUUID()).with("origin_instance_id", null)));
        assertRefused(() -> insert(imported(space, UUID.randomUUID()).with("comparability_class", "c1")));
        assertRefused(() -> insert(selfReport().with("canonical_item_key", work)));
        assertRefused(() -> insert(selfReport().with("work_ref", item)));
        assertRefused(() -> insert(selfReport()
                .with("origin_instance_id", UUID.randomUUID())
                .with("origin_portable_id", UUID.randomUUID())));
        insert(selfReport());
    }

    @Test
    void shouldRefuseBadValues() {
        assertRefused(() -> insert(review().with("made_by", "GUESS")));
        assertRefused(() -> insert(review().with("outcome", "COULD_NOT_DETERMINE")));
        assertRefused(() -> insert(review().with("identity_key", "local/7/12")));
        assertRefused(() -> insert(review().with("identity_key", "Software/Verify")));
        assertRefused(() -> insert(review().with("identity_key", "verify")));
        assertRefused(() -> insert(review().with("revision", 0L)));
        assertRefused(() -> insert(review().with("occurred_week", MONDAY.plusDays(1))));
        assertRefused(() -> insert(review().with("occurred_week", null)));
    }

    @Test
    void shouldAdmitOnlyAnActivePoint() {
        assertRefused(() -> insert(review().with("state", "WITHDRAWN")));
        assertRefused(() -> insert(review().with("state", "DELETED")
                .with("outcome", null)
                .with("occurred_week", null)
                .with("comparability_class", null)
                .with("work_ref", null)));
        assertRefused(() -> insert(review().with("state", "GONE")));
    }

    @Test
    void shouldRefuseAChangeOfAFixedColumn() {
        UUID id = insert(review().with("work_ref", null));
        UUID imported = insert(imported(personalSpace(person), UUID.randomUUID()));
        var other = data.inAnotherWorkspace(course);
        memberships.createMembership(other.workspace(), person, WorkspaceRole.MEMBER);

        for (String change : List.of(
                "id = gen_random_uuid()",
                "portable_id = gen_random_uuid()",
                "workspace_id = " + id(other.workspace()),
                "account_id = " + other.account().getId(),
                "made_by = 'SELF_REPORT', canonical_item_key = NULL",
                "identity_key = 'software-engineering/scope-the-change'",
                "canonical_item_key = '" + digest("another") + "'",
                "comparability_class = 'c2'",
                "work_ref = " + item)) {
            assertRefused(() -> set(id, change + ", revision = revision + 1"));
        }
        assertRefused(() -> set(imported, "origin_instance_id = gen_random_uuid(), revision = revision + 1"));
        assertRefused(() -> set(imported, "origin_portable_id = gen_random_uuid(), revision = revision + 1"));
    }

    @Test
    void shouldWithdrawRestoreAndDeleteWithARisingRevision() {
        UUID id = insert(review());
        UUID imported = insert(imported(personalSpace(person), UUID.randomUUID()));
        var before = row(id);

        assertThat(set(id, "state = 'WITHDRAWN', revision = 2")).isOne();
        assertThat(set(id, "state = 'ACTIVE', revision = 3")).isOne();
        assertThat(set(id, "outcome = 'NOT_MET', occurred_week = occurred_week + 7, revision = 4"))
                .isOne();
        assertThat(set(id, "state = 'WITHDRAWN', revision = 5")).isOne();
        assertThat(set(id, deletion(6))).isOne();
        assertThat(set(imported, deletion(2))).isOne();

        var tombstone = row(id);
        assertThat(tombstone)
                .containsEntry("state", "DELETED")
                .containsEntry("revision", 6L)
                .containsEntry("outcome", null)
                .containsEntry("occurred_week", null)
                .containsEntry("comparability_class", null)
                .containsEntry("work_ref", null);
        for (String kept : List.of("portable_id", "workspace_id", "account_id", "made_by", "identity_key")) {
            assertThat(tombstone.get(kept)).as(kept).isEqualTo(before.get(kept));
        }
        assertThat(tombstone).containsEntry("canonical_item_key", work);
        assertThat(row(imported).get("origin_portable_id")).isNotNull();
    }

    @Test
    void shouldRefuseAChangeThatDoesNotRaiseTheRevision() {
        UUID id = insert(review());

        assertRefused(() -> set(id, "state = 'WITHDRAWN'"));
        assertRefused(() -> set(id, "outcome = 'NOT_MET'"));
        assertRefused(() -> set(id, "occurred_week = occurred_week + 7"));
        assertThat(set(id, "revision = 3")).isOne();
        assertRefused(() -> set(id, "revision = 2"));
        assertRefused(() -> set(id, "state = 'WITHDRAWN', revision = 3"));
    }

    @Test
    void shouldKeepATombstoneFinalAndEmpty() {
        UUID kept = insert(review());
        assertRefused(() -> set(kept, "state = 'DELETED', revision = 2"));

        assertThat(set(kept, deletion(2))).isOne();
        assertRefused(() -> set(kept, "revision = 3"));
        assertRefused(() -> set(
                kept,
                "state = 'ACTIVE', outcome = 'MET', occurred_week = '" + MONDAY
                        + "', comparability_class = 'c1', revision = 3"));
        assertThat(row(kept)).containsEntry("revision", 2L);
    }

    @Test
    void shouldKeepThePointWhenItsItemGoes() {
        UUID id = insert(review());
        var before = row(id);

        jdbc.update("DELETE FROM item WHERE id = ?", item);

        var after = row(id);
        assertThat(after.get("work_ref")).isNull();
        before.remove("work_ref");
        after.remove("work_ref");
        assertThat(after).isEqualTo(before);
    }

    @Test
    void shouldDeleteThePointsWithTheirWorkspaceOrAccount() {
        var other = data.inAnotherWorkspace(course);
        memberships.createMembership(other.workspace(), person, WorkspaceRole.MEMBER);
        UUID here = insert(review());
        UUID there = insert(review().with("workspace_id", id(other.workspace()))
                .with("work_ref", other.item().getId())
                .with("identity_key", "software-engineering/scope-the-change"));
        long classmate = account(Account.Status.ACTIVE);
        memberships.createMembership(other.workspace(), classmate, WorkspaceRole.MEMBER);
        UUID theirs = insert(review().with("workspace_id", id(other.workspace()))
                .with("account_id", classmate)
                .with("work_ref", other.item().getId()));

        lifecycle.purgeWorkspace(course.workspace().getWorkspaceSlug());
        assertThat(count("id = '" + here + "'")).isZero();
        assertThat(count("id = '" + there + "'")).isOne();

        // The membership restricts the account row.
        jdbc.update("DELETE FROM membership WHERE account_id = ?", classmate);
        jdbc.update("DELETE FROM account WHERE id = ?", classmate);
        assertThat(count("id = '" + theirs + "'")).isZero();
        assertThat(count("id = '" + there + "'")).isOne();
    }

    @Test
    void shouldMakeALeaveWaitForAPointThatIsBeingInserted() throws Exception {
        long classmate = Objects.requireNonNull(data.member(workspace).getId());
        var point = review().with("account_id", classmate);
        var writing = HeldTransaction.holdIn(transactions, jdbc, () -> insert(point));

        // A leave keeps the membership row and sets left_at. Its removal of points stands in for a leave under Closed,
        // which must write left_at before it deletes: that write waits for the insert's share lock on the membership.
        var leave = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> {
                    memberships.leave(workspace, classmate);
                    entities.flush();
                    jdbc.update(
                            "DELETE FROM growth_point WHERE workspace_id = ? AND account_id = ?", workspace, classmate);
                }),
                Thread::startVirtualThread);
        writing.commitAfter(leave);
        leave.join();

        assertThat(count("account_id = " + classmate)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT left_at IS NOT NULL FROM membership WHERE workspace_id = ? AND account_id = ?",
                        Boolean.class,
                        workspace,
                        classmate))
                .isTrue();
        assertRefused(() -> insert(review().with("account_id", classmate)));
    }

    @Test
    void shouldHoldOnlyTheAccountWorkspaceAndItemKeys() {
        var keys = jdbc.queryForList(
                "SELECT c.conname, f.relname, c.confdeltype FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid"
                        + " JOIN pg_class f ON f.oid = c.confrelid WHERE t.relname = 'growth_point' AND c.contype = 'f'"
                        + " ORDER BY c.conname");

        assertThat(keys)
                .extracting(key -> key.get("conname") + "->" + key.get("relname") + ":" + key.get("confdeltype"))
                .containsExactly(
                        "sfk_growth_point_account->account:c",
                        "sfk_growth_point_work_ref->item:n",
                        "sfk_growth_point_workspace->workspace:c");
    }

    /** One row's columns, with a fluent override. */
    private static final class Point {
        private final Map<String, @Nullable Object> columns = new LinkedHashMap<>();

        Point with(String column, @Nullable Object value) {
            columns.put(column, value);
            return this;
        }
    }

    private Point review() {
        return new Point()
                .with("id", UUID.randomUUID())
                .with("portable_id", UUID.randomUUID())
                .with("revision", 1L)
                .with("workspace_id", workspace)
                .with("account_id", person)
                .with("made_by", "REVIEW")
                .with("identity_key", PRACTICE)
                .with("comparability_class", "c1")
                .with("canonical_item_key", work)
                .with("work_ref", item)
                .with("outcome", "MET")
                .with("occurred_week", MONDAY)
                .with("state", "ACTIVE");
    }

    private Point selfReport() {
        return review().with("made_by", "SELF_REPORT")
                .with("canonical_item_key", null)
                .with("work_ref", null);
    }

    private Point imported(long space, UUID originPortableId) {
        return review().with("workspace_id", space)
                .with("made_by", "IMPORT")
                .with("comparability_class", null)
                .with("canonical_item_key", null)
                .with("work_ref", null)
                .with("origin_instance_id", UUID.fromString("00000000-0000-4000-8000-000000000001"))
                .with("origin_portable_id", originPortableId);
    }

    private UUID insert(Point point) {
        var columns = point.columns;
        jdbc.update(
                "INSERT INTO growth_point (" + String.join(", ", columns.keySet()) + ") VALUES ("
                        + String.join(
                                ", ", columns.keySet().stream().map(c -> "?").toList()) + ")",
                columns.values().toArray());
        return (UUID) Objects.requireNonNull(columns.get("id"));
    }

    private static String deletion(long revision) {
        return "state = 'DELETED', outcome = NULL, occurred_week = NULL, comparability_class = NULL, work_ref = NULL,"
                + " revision = " + revision;
    }

    private int set(UUID id, String change) {
        return jdbc.update("UPDATE growth_point SET " + change + " WHERE id = ?", id);
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.queryForMap("SELECT * FROM growth_point WHERE id = ?", id);
    }

    private long count(String where) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM growth_point WHERE " + where, Long.class));
    }

    private static void assertRefused(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private long account(Account.Status status) {
        return Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
    }

    /** The account's personal space, with its owner's membership. */
    private long personalSpace(long account) {
        // A personal slug is 16 characters of lowercase base32; each hex digit of the account maps to one letter.
        String slug = "me--"
                + HexFormat.of()
                        .toHexDigits(account)
                        .chars()
                        .mapToObj(digit -> String.valueOf((char) ('a' + Character.digit(digit, 16))))
                        .collect(Collectors.joining());
        long space = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO workspace (slug, display_name, account_login, account_type, status, kind,"
                        + " personal_account_id) VALUES (?, 'Personal space', ?, 'USER', 'ACTIVE', 'PERSONAL', ?)"
                        + " RETURNING id",
                Long.class,
                slug,
                slug,
                account));
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                space,
                account);
        return space;
    }

    private static String digest(String address) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
