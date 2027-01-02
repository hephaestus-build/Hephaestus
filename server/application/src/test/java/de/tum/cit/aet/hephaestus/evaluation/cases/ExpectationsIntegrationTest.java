package de.tum.cit.aet.hephaestus.evaluation.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Two admins and two workspaces write the expectation of one test case. */
class ExpectationsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private Expectations expectations;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipRepository memberships;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private Scenario scenario;
    private long workspace;
    private long first;
    private long second;
    private long version;
    private Expectations.Key work;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        first = Objects.requireNonNull(scenario.account().getId());
        second = admin(scenario);
        version = scenario.practice().versionId();
        work = new Expectations.Key(savedCase(scenario), scenario.practice().id(), null, null);
    }

    private long admin(Scenario of) {
        var account = accounts.saveAndFlush(new Account("Second admin"));
        var membership = new Membership();
        membership.setId(new Membership.Id(of.workspace().getId(), account.getId()));
        membership.setWorkspace(of.workspace());
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.saveAndFlush(membership);
        return Objects.requireNonNull(account.getId());
    }

    private UUID savedCase(Scenario of) {
        var id = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO evaluation_case(id,workspace_id,account_id,item_id,item_version,captured_at,dependencies)
                VALUES(?,?,?,?,'version',now(),
                  jsonb_build_object('practiceId',?,'kind','github.pull_request','identities','[]'::jsonb,
                    'repositories','[]'::jsonb,'roles','[]'::jsonb,'writers','[]'::jsonb))
                """,
                id,
                of.workspace().getId(),
                of.account().getId(),
                of.item().getId(),
                of.practice().id());
        return id;
    }

    private long stored() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM case_expectation WHERE case_id=?", Long.class, work.caseId()));
    }

    @Test
    void erasureKeepsTheDecisionAndInvalidatesTheOldRevision(@Autowired ExpectationText text) {
        var original = expectations.write(
                workspace,
                first,
                work,
                new Expectations.Answer(version, CheckOutcome.MET, "A private explanation.", 0));
        long revision = Objects.requireNonNull(original.current()).revision();
        var request =
                new TextErasure.Request(UUID.randomUUID(), workspace, new PersonScope(first, List.of(), List.of()));
        var words = new ArrayList<String>();
        text.collect(request, words::add);
        assertThat(words).containsExactly("A private explanation.");
        assertThat(text.replace(request, word -> word)).isOne();
        assertThat(text.replace(request, word -> word)).isZero();

        var stale = expectations.write(
                workspace, second, work, new Expectations.Answer(version, CheckOutcome.NOT_MET, "Old edit.", revision));
        assertThat(stale.saved()).isFalse();
        var kept = Objects.requireNonNull(stale.current());
        assertThat(kept.expected()).isEqualTo(CheckOutcome.MET);
        assertThat(kept.why()).isEqualTo("[erased]");
        assertThat(kept.revision()).isEqualTo(revision + 1);
    }

    @Test
    void shouldKeepAnExplanationThatQuotesAnErasedPersonWhenAnotherAdminWroteIt(@Autowired ExpectationText text) {
        var written = expectations.write(
                workspace,
                second,
                work,
                new Expectations.Answer(version, CheckOutcome.MET, "They wrote: a quoted sentence.", 0));
        var quoted =
                new TextErasure.Request(UUID.randomUUID(), workspace, new PersonScope(first, List.of(), List.of()));

        assertThat(text.replace(quoted, word -> "[erased]")).isZero();

        var stale = expectations.write(
                workspace, first, work, new Expectations.Answer(version, CheckOutcome.NOT_MET, "Old edit.", 0));
        assertThat(stale.current()).isEqualTo(written.current());
    }

    @Test
    void shouldGiveTheSecondAdminAConflictWithTheFirstAnswerWhenBothReadTheSameRevision() {
        var opened = expectations.write(workspace, first, work, new Expectations.Answer(version, null, "", 0));
        assertThat(opened.saved()).isTrue();
        long read = Objects.requireNonNull(opened.current()).revision();

        var winner = expectations.write(
                workspace,
                first,
                work,
                new Expectations.Answer(version, CheckOutcome.NOT_MET, "No reason given.", read));
        var loser = expectations.write(
                workspace, second, work, new Expectations.Answer(version, CheckOutcome.MET, "The issue has it.", read));

        assertThat(winner.saved()).isTrue();
        assertThat(loser.saved()).isFalse();
        assertThat(loser.current()).isEqualTo(winner.current());
        assertThat(Objects.requireNonNull(loser.current()).expected()).isEqualTo(CheckOutcome.NOT_MET);
        assertThat(loser.current().changedBy()).isEqualTo(first);

        var again = expectations.write(
                workspace,
                second,
                work,
                new Expectations.Answer(
                        version,
                        CheckOutcome.MET,
                        "The issue has it.",
                        loser.current().revision()));
        assertThat(again.saved()).isTrue();
        assertThat(Objects.requireNonNull(again.current()).why()).isEqualTo("The issue has it.");
        assertThat(stored()).isEqualTo(1);
    }

    @Test
    void shouldKeepTheFirstRowWhenTwoAdminsBothSawNoExpectation() {
        var winner = expectations.write(
                workspace, first, work, new Expectations.Answer(version, CheckOutcome.MET, "First.", 0));
        var loser = expectations.write(
                workspace, second, work, new Expectations.Answer(version, CheckOutcome.NOT_MET, "Second.", 0));

        assertThat(winner.saved()).isTrue();
        assertThat(loser.saved()).isFalse();
        assertThat(Objects.requireNonNull(loser.current()).why()).isEqualTo("First.");
        assertThat(stored()).isEqualTo(1);
    }

    @Test
    void shouldRaiseTheRevisionWhenAnAnswerIsOpenedAgain() {
        var decided = expectations.write(
                workspace, first, work, new Expectations.Answer(version, CheckOutcome.MET, "First.", 0));
        long read = Objects.requireNonNull(decided.current()).revision();

        var open = expectations.write(
                workspace, first, work, new Expectations.Answer(version, null, "Not sure any more.", read));
        var stale = expectations.write(
                workspace,
                second,
                work,
                new Expectations.Answer(version, CheckOutcome.MET, "From the old page.", read));

        assertThat(Objects.requireNonNull(open.current()).expected()).isNull();
        assertThat(open.current().revision()).isGreaterThan(read);
        assertThat(stale.saved()).isFalse();
        assertThat(stale.current()).isEqualTo(open.current());
    }

    @Test
    void shouldRequireTheVersionOfThisLearningEntryInThisWorkspace(@Autowired PublishedCriteria published) {
        var other = published.pin(workspace, "another-practice");
        var foreign = data.scenario().practice();
        assertThat(expectations
                        .write(workspace, first, work, new Expectations.Answer(version, CheckOutcome.MET, "Ours.", 0))
                        .saved())
                .isTrue();
        for (var wrong : List.of(
                new PublishedCriteria.PracticePin(work.practiceId(), other.versionId()),
                new PublishedCriteria.PracticePin(foreign.id(), foreign.versionId()))) {
            assertThatThrownBy(() -> owner.update("""
                    UPDATE case_expectation SET practice_id=?,decided_at_version_id=?
                    WHERE workspace_id=? AND case_id=?
                    """, wrong.id(), wrong.versionId(), workspace, work.caseId()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("sfk_case_expectation_version");
        }
        assertThat(stored()).isOne();
    }

    @Test
    void shouldHideAndRefuseTheCaseOfAnotherWorkspaceWhenAnAdminOfThisWorkspaceAsks() {
        expectations.write(workspace, first, work, new Expectations.Answer(version, CheckOutcome.MET, "Ours.", 0));
        var other = data.scenario();
        long otherWorkspace = Objects.requireNonNull(other.workspace().getId());
        long otherAdmin = Objects.requireNonNull(other.account().getId());
        var theirs = new Expectations.Key(work.caseId(), other.practice().id(), null, null);

        assertThat(expectations.ofCases(otherWorkspace, List.of(work.caseId()))).isEmpty();
        assertThatThrownBy(() -> expectations.write(
                        otherWorkspace,
                        otherAdmin,
                        theirs,
                        new Expectations.Answer(other.practice().versionId(), CheckOutcome.NOT_MET, "Theirs.", 0)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(expectations
                        .write(
                                otherWorkspace,
                                otherAdmin,
                                theirs,
                                new Expectations.Answer(
                                        other.practice().versionId(), CheckOutcome.NOT_MET, "Theirs.", 1))
                        .saved())
                .isFalse();
        assertThatThrownBy(() -> expectations.write(
                        workspace,
                        otherAdmin,
                        work,
                        new Expectations.Answer(version, CheckOutcome.NOT_MET, "Theirs.", 1)))
                .isInstanceOf(EntityNotFoundException.class);

        assertThat(expectations.ofCases(workspace, List.of(work.caseId())).get(work.caseId()))
                .singleElement()
                .satisfies(kept -> assertThat(kept.why()).isEqualTo("Ours."));
    }

    @Test
    void shouldRefuseAMemberWhoIsNoAdmin() {
        long member = Objects.requireNonNull(data.member(workspace).getId());

        assertThatThrownBy(() -> expectations.write(
                        workspace, member, work, new Expectations.Answer(version, CheckOutcome.MET, "Mine.", 0)))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(stored()).isZero();
    }

    @Test
    void shouldRemoveTheExpectationsWithTheirTestCase() {
        expectations.write(workspace, first, work, new Expectations.Answer(version, CheckOutcome.MET, "Ours.", 0));

        fixtureSql.write(jdbc -> assertThat(jdbc.queryForObject(
                        "SELECT public.erase_evaluation_cases(?,ARRAY[?]::uuid[])",
                        Long.class,
                        workspace,
                        work.caseId()))
                .isOne());

        assertThat(stored()).isZero();
    }

    private List<UUID> casesToEraseFor(long account) {
        return fixtureSql
                .read(jdbc -> jdbc.queryForList(
                        "SELECT id FROM public.person_evaluation_cases(?,'[]'::jsonb,'{}'::bigint[],'[]'::jsonb)",
                        UUID.class,
                        account))
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    @Test
    void shouldSelectTheTestCaseForErasureWhenAnExpectedAnswerIsAboutThePerson() {
        assertThat(casesToEraseFor(second)).isEmpty();

        var aboutSecond = new Expectations.Key(work.caseId(), work.practiceId(), second, "AUTHOR");
        expectations.write(
                workspace,
                first,
                aboutSecond,
                new Expectations.Answer(version, CheckOutcome.NOT_MET, "No reason given.", 0));

        assertThat(casesToEraseFor(second)).containsExactly(work.caseId());
        assertThat(casesToEraseFor(first)).containsExactly(work.caseId());
    }

    /** The person deletes their own account. The account row stays without a name, so no foreign key does this work. */
    @Test
    void shouldLeaveNothingOfAPersonInTestCasesWhenTheirAccountIsDeleted(@Autowired AccountService service) {
        var account = accounts.findById(second).orElseThrow();
        var answer = new Expectations.Answer(version, CheckOutcome.MET, "The issue has it.", 0);
        var own = new Expectations.Key(
                savedCase(new Scenario(scenario.workspace(), account, scenario.practice(), scenario.item())),
                work.practiceId(),
                null,
                null);
        var aboutThem = new Expectations.Key(savedCase(scenario), work.practiceId(), second, "AUTHOR");
        expectations.write(workspace, second, own, answer);
        expectations.write(workspace, first, aboutThem, answer);
        expectations.write(
                workspace,
                first,
                work,
                new Expectations.Answer(version, CheckOutcome.MET, "A separate explanation.", 0));

        service.softDelete(second);

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(fixtureSql
                                .asCaller(accounts)
                                .findById(second)
                                .orElseThrow()
                                .getStatus())
                        .isEqualTo(Account.Status.DELETED));
        assertThat(owner.queryForList("SELECT id FROM evaluation_case WHERE workspace_id=?", UUID.class, workspace))
                .containsExactly(work.caseId());
        assertThat(expectations.ofCases(workspace, List.of(own.caseId(), aboutThem.caseId(), work.caseId())))
                .containsOnlyKeys(work.caseId())
                .hasEntrySatisfying(
                        work.caseId(),
                        kept -> assertThat(kept).singleElement().satisfies(row -> {
                            assertThat(row.why()).isEqualTo("A separate explanation.");
                            assertThat(row.changedBy()).isEqualTo(first);
                        }));
    }
}
