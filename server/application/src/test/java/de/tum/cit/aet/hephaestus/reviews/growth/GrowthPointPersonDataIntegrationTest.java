package de.tum.cit.aet.hephaestus.reviews.growth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataReceiptCounts;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.adapter.GrowthPointPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * What a person-data request lists and erases of a person's growth points (4956-DESIGN rows E1 to E6). The rows are
 * written with SQL, because nothing writes them yet.
 */
class GrowthPointPersonDataIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GrowthPointPersonDataCatalog catalog;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    private long student;
    private long classmate;
    private long course;
    private long other;

    @BeforeEach
    void setUp() {
        student = account();
        classmate = account();
        course = workspace();
        other = workspace();
    }

    @Test
    void shouldEraseThePersonsPointsInEveryWorkspaceAndKeepAnotherPersons() {
        point(course, student, "a");
        point(other, student, "b");
        UUID tombstone = point(course, student, "c");
        jdbc.update(
                "UPDATE growth_point SET state = 'DELETED', outcome = NULL, occurred_week = NULL,"
                        + " comparability_class = NULL, revision = 2 WHERE id = ?",
                tombstone);
        UUID theirs = point(course, classmate, "a");

        UUID request = eraseThroughARequest(student);

        // The store did the work, and not a database cascade: an erasure keeps the account row.
        var receipts = PersonDataReceiptCounts.of(
                mapper, Objects.requireNonNull(personData.get(request).request().getCompletedJson()));
        assertThat(receipts).containsEntry("growth_point", 3L);
        assertThat(points(student)).isZero();
        assertThat(count(theirs)).isOne();
    }

    @Test
    void shouldListOnlyThePersonsPointsWithoutTheWorkDigestOrTheItem() {
        UUID mine = point(course, student, "a");
        point(course, classmate, "a");

        var records = store().export(store().select(scope(student)), scope(student));

        assertThat(records).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(mine.toString());
            assertThat(record.propertyNames())
                    .containsExactlyInAnyOrder(
                            "id",
                            "workspace_id",
                            "portable_id",
                            "revision",
                            "made_by",
                            "identity_key",
                            "comparability_class",
                            "outcome",
                            "occurred_week",
                            "state",
                            "origin_instance_id",
                            "origin_portable_id");
        });
    }

    @Test
    void shouldErasePointsWrittenAfterThePreviewAndChangeNothingWhenRunAgain() {
        point(course, student, "a");
        var frozen = store().select(scope(student));
        UUID late = point(other, student, "b");

        long first = erase(frozen);
        long again = erase(frozen);

        assertThat(first).isEqualTo(2);
        assertThat(again).isZero();
        assertThat(count(late)).isZero();
    }

    @Test
    void shouldSelectAndEraseNothingForAnotherPersonOrAPersonWithoutAnAccount() {
        UUID mine = point(course, student, "a");

        for (PersonScope person : List.of(scope(account()), new PersonScope(null, List.of(), List.of()))) {
            var selected = store().select(person);
            assertThat(selected.rows()).isEmpty();
            assertThat(transactions.<Long>execute(status -> store().erase(selected, person)))
                    .isZero();
        }
        assertThat(count(mine)).isOne();
    }

    @Test
    void shouldEraseEveryPointThroughAnAccountErasureAndOneThatIsInsertedMeanwhile() throws Exception {
        point(course, student, "a");
        point(other, student, "b");
        var writing = HeldTransaction.holdIn(transactions, jdbc, () -> point(course, student, "c"));
        var points = TestErasure.of(beans).only("growth_point", "account").build();

        var erasure = CompletableFuture.runAsync(() -> points.eraseForAccount(student), Thread::startVirtualThread);
        writing.commitAfter(erasure);
        erasure.join();
        ErasureFixtures.goOnPastOpenWrites(points, student);

        assertThat(points(student)).isZero();
    }

    private PersonDataContributor store() {
        return catalog.contributors().getFirst();
    }

    private long erase(PersonDataSelection frozen) {
        return Objects.requireNonNull(transactions.<Long>execute(status -> store().erase(frozen, scope(student))));
    }

    /** A new workspace that both people are members of. */
    private long workspace() {
        var scenario = data.scenario();
        for (long account : new long[] {student, classmate})
            memberships.createMembership(scenario.workspace(), account, WorkspaceRole.MEMBER);
        return Objects.requireNonNull(scenario.workspace().getId());
    }

    /** A review point; {@code work} makes the work digest distinct. */
    private UUID point(long workspace, long account, String work) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO growth_point (id, portable_id, revision, workspace_id, account_id, made_by, identity_key,"
                        + " comparability_class, canonical_item_key, outcome, occurred_week, state)"
                        + " VALUES (?, gen_random_uuid(), 1, ?, ?, 'REVIEW', 'software-engineering/say-how-to-verify',"
                        + " 'c1', ?, 'MET', ?, 'ACTIVE')",
                id,
                workspace,
                account,
                work.repeat(64),
                LocalDate.of(2026, 11, 23));
        return id;
    }

    private long points(long account) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM growth_point WHERE account_id = ?", Long.class, account));
    }

    private long count(UUID id) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM growth_point WHERE id = ?", Long.class, id));
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    /** An administrator's erasure of the person, through a person-data request. */
    private UUID eraseThroughARequest(long subject) {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID id = personData
                .preview(administratorId, subject, List.of())
                .request()
                .getId();
        personData.requestErasure(id, administratorId, true, false);
        ErasureFixtures.run(personData, id);
        return id;
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }
}
