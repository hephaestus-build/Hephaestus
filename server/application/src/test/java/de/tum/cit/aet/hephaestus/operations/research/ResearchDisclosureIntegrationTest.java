package de.tum.cit.aet.hephaestus.operations.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction.Days;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.auth.consent.ResearchConsentTestSupport;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.operations.research.adapter.ResearchDisclosureWorkspacePurge;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.RecoveredResearchPeriods;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The release, removal and closure paths against the real schema and SQL: tenancy, consent identity,
 * legacy history, sentinel text and the protected mapping's lifecycle.
 */
class ResearchDisclosureIntegrationTest extends BaseIntegrationTest {

    /**
     * A floor that one participant meets. These tests check consent, tenancy and the mapping's lifecycle; the floor of
     * ADR 0141 decision 2 has its own tests below and in the controller test, where the server's real floor applies.
     */
    private static final ResearchProperties ANY_FLOOR = new ResearchProperties(1);

    private static final List<String> SENTINELS = List.of(
            "SENTINEL_RESULT_SUMMARY",
            "SENTINEL_RESULT_EXPLANATION",
            "SENTINEL_EVIDENCE_QUOTE",
            "ghp_SENTINELSECRETTOKEN",
            "SENTINEL_PROBLEM_SUMMARY",
            "SENTINEL_PROBLEM_EXPLANATION",
            "SENTINEL_NEXT_STEP",
            "SENTINEL_FEEDBACK_BODY",
            "SENTINEL_RESPONSE_COMMENT",
            "SENTINEL_DECISION_NOTE",
            "SENTINEL_MARK_REASON",
            "SENTINEL_NONCONSENTING_SUMMARY",
            "https://sentinel.example",
            "Recorded result",
            "The captured change supports this result.",
            "A recorded problem",
            "The captured change introduces the problem.",
            "Adjust the changed branch.",
            "changed();");

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ResearchDatasetRepository datasetRows;

    @Autowired
    MembershipPageQuery members;

    @Autowired
    ResearchResults results;

    @Autowired
    MentorFigures mentor;

    @Autowired
    Reviews reviews;

    @Autowired
    FeedbackPractices practices;

    @Autowired
    WorkItems workItems;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    ResearchDisclosureRepository disclosures;

    @Autowired
    ResearchDisclosureAccountErasureAdapter accountErasure;

    @Autowired
    PrivacyJournal journal;

    @Autowired
    ResearchDisclosureSubjectRepository subjects;

    @Autowired
    AuditLog audit;

    @Autowired
    RecoveredResearchPeriods periods;

    @Autowired
    JsonMapper mapper;

    @Autowired
    PracticeVersionService versions;

    ConsentService consent;
    ResearchDatasetReader source;
    ResearchDisclosureRecorder recorder;
    Scenario course;
    Instant at;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        // Built by hand over the real ledger so the test shares the cached context; the transactions
        // the proxies would open are opened below with the same isolation.
        consent = ResearchConsentTestSupport.forOrganization(context, "AET");
        source = new ResearchDatasetReader(
                datasetRows, members, consent, results, mentor, reviews, practices, workItems);
        recorder = new ResearchDisclosureRecorder(disclosures, subjects, consent, audit, journal, ANY_FLOOR, periods);
        course = data.scenario();
        at = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS);
    }

    private <T> T write(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> work.get()));
    }

    private ResearchSnapshot snapshot(long workspaceId) {
        var template = new TransactionTemplate(transactions);
        template.setReadOnly(true);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return Objects.requireNonNull(template.execute(
                status -> source.read(workspaceId, at.minus(1, ChronoUnit.DAYS), at.plus(1, ChronoUnit.DAYS))));
    }

    private static final class Released {
        private final ResearchDisclosure disclosure;
        private final byte[] bytes;
        private final Map<Long, String> keys;

        private Released(ResearchDisclosure disclosure, byte[] bytes, Map<Long, String> keys) {
            this.disclosure = disclosure;
            this.bytes = bytes;
            this.keys = keys;
        }

        ResearchDisclosure disclosure() {
            return disclosure;
        }

        byte[] bytes() {
            return bytes;
        }

        Map<Long, String> keys() {
            return keys;
        }
    }

    private Released release(long workspaceId, Instant useUntil) {
        ResearchSnapshot snapshot = snapshot(workspaceId);
        return authorize(snapshot, useUntil);
    }

    private Released authorize(ResearchSnapshot read, Instant useUntil) {
        // The export of these cases names no bundled standard, whichever this release ships.
        var snapshot = new ResearchSnapshot(
                read.workspaceId(),
                read.cutoff(),
                read.question(),
                read.grants(),
                read.rows()
                        .withBundle(new BundleMatch(
                                read.rows().bundle().practices(),
                                read.rows().bundle().versions(),
                                Map.of())));
        UUID id = UUID.randomUUID();
        var assembled = ResearchDatasetAssembler.assemble(
                snapshot,
                id,
                at.minus(1, ChronoUnit.DAYS),
                at.plus(1, ChronoUnit.DAYS),
                useUntil,
                20,
                new ResearchDataset.StandardSource(
                        ResearchDisclosureService.CATALOG_RESOURCE, "0.0.0-development", "DEVELOPMENT", null),
                ResearchPseudonyms.fresh(new SecureRandom()));
        byte[] bytes = mapper.writeValueAsBytes(assembled.dataset());
        var disclosure = write(() -> recorder.authorize(
                new ResearchDisclosureRecorder.Release(
                        id,
                        snapshot.workspaceId(),
                        at.minus(1, ChronoUnit.DAYS),
                        at.plus(1, ChronoUnit.DAYS),
                        useUntil,
                        ResearchDisclosureService.sha256(bytes),
                        assembled.receiptCounts()),
                snapshot,
                assembled.participantKeys(),
                Objects.requireNonNull(course.account().getId()),
                Instant.now()));
        return new Released(disclosure, bytes, assembled.participantKeys());
    }

    private long decide(long accountId, boolean granted, Instant occurredAt) {
        jdbc.update(
                "INSERT INTO"
                        + " consent_decision(account_id,purpose,granted,mechanism,notice_version,research_organization,occurred_at)"
                        + " VALUES (?,'RESEARCH_PARTICIPATION',?,'ACCOUNT_SETTINGS',?,'AET',?)",
                accountId,
                granted,
                ResearchConsentTestSupport.wordingVersion(),
                Timestamp.from(occurredAt));
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT max(id) FROM consent_decision WHERE account_id = ?", Long.class, accountId));
    }

    private void legacy(Result result) {
        // Only migration creates version-0 rows; the write guard must keep refusing them.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    // The practice version stays as migration retained it; only capture-contract fields go.
                    "UPDATE result SET evidence_version=0,item_version=NULL,coverage=NULL,"
                            + "evidence=CAST(? AS jsonb) WHERE workspace_id=? AND id=?",
                    "{\"citations\":[{\"quote\":\"SENTINEL_EVIDENCE_QUOTE ghp_SENTINELSECRETTOKEN\","
                            + "\"url\":\"https://sentinel.example/pr/1\"}]}",
                    result.getWorkspaceId(),
                    result.getId());
        });
    }

    private UUID feedback(Result result, String body) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body,created_at)"
                        + " VALUES (?,?,?,?,'PRACTICE_PAGE','READY',?,?)",
                id,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getDeveloperId(),
                body,
                Timestamp.from(at));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES (?,?,?,?,?,0)",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                id,
                result.getId(),
                result.getDeveloperId());
        return id;
    }

    private void respond(
            long workspaceId,
            UUID feedbackId,
            @Nullable String resolution,
            @Nullable String usefulness,
            Instant answeredAt) {
        jdbc.update(
                "INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,usefulness,comment,created_at)"
                        + " VALUES (?,?,?,?,?,'SENTINEL_RESPONSE_COMMENT',?)",
                UUID.randomUUID(),
                workspaceId,
                feedbackId,
                resolution,
                usefulness,
                Timestamp.from(answeredAt));
    }

    @Test
    void shouldReleaseEveryConsentingRowOfOneWorkspaceIncludingLegacyHistoryAndNoText() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        Result migrated = data.result(course, ResultOutcome.NOT_MET, at.minusSeconds(60));
        data.end(migrated, at.minusSeconds(30));
        legacy(migrated);
        Result current = data.result(course, ResultOutcome.NOT_MET, at);
        UUID piece = feedback(current, "SENTINEL_FEEDBACK_BODY https://sentinel.example");
        // The developer marked the piece addressed, replaced that with a rating, then disagreed and kept the
        // rating. The rows go in newest first, so only the read's order exports them as answered.
        respond(workspace, piece, "DISAGREE", "UNHELPFUL", at.plusSeconds(20));
        respond(workspace, piece, null, "UNHELPFUL", at.plusSeconds(10));
        respond(workspace, piece, "ADDRESSED", null, at.plusSeconds(5));
        // No code writes this reason now, but stored rows keep it.
        UUID held = feedback(current, "SENTINEL_FEEDBACK_BODY held back");
        jdbc.update(
                "UPDATE feedback SET state='WITHHELD', stop_reason='REACTED_DISAGREE' WHERE workspace_id=? AND id=?",
                workspace,
                held);
        jdbc.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note)"
                        + " VALUES (?,?,?,'WITHDRAW',?,'SENTINEL_DECISION_NOTE')",
                UUID.randomUUID(),
                workspace,
                piece,
                participant);
        data.mark(current, ResultMarkKind.INCORRECT, participant);
        jdbc.update("UPDATE result_mark SET reason='SENTINEL_MARK_REASON' WHERE workspace_id=?", workspace);
        // A member who never agreed, in the same workspace and review.
        var outsider = data.member(workspace);
        Result outsiderResult = data.result(
                forPractice(outsider),
                ResultOutcome.NOT_MET,
                at.plusSeconds(120),
                at.plusSeconds(120),
                Objects.requireNonNull(current.getItemVersion()));
        reuse(current, outsiderResult);
        // A consenting person in another workspace.
        Scenario other = data.scenario();
        decide(Objects.requireNonNull(other.account().getId()), true, at.minus(10, ChronoUnit.DAYS));
        data.result(other, ResultOutcome.NOT_MET, at);

        Released released = release(workspace, Instant.now().plus(365, ChronoUnit.DAYS));
        String json = new String(released.bytes(), StandardCharsets.UTF_8);

        for (String sentinel : SENTINELS) assertThat(json).doesNotContain(sentinel);
        for (Object raw :
                List.of(current.getId(), migrated.getId(), piece, held, participant, outsider.getId(), workspace)) {
            assertThat(json).as("raw identifier %s", raw).doesNotContain("\"" + raw + "\"");
        }
        assertThat(json).doesNotContain(course.workspace().getWorkspaceSlug());
        var dataset = mapper.readValue(released.bytes(), ResearchDataset.class);
        long owned = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM result WHERE workspace_id=? AND person_account_id=?",
                Long.class,
                workspace,
                participant));
        long ownedProblems = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM problem p JOIN result r ON r.id=p.result_id AND r.workspace_id=p.workspace_id"
                        + " WHERE r.workspace_id=? AND r.person_account_id=?",
                Long.class,
                workspace,
                participant));
        assertThat(dataset.results()).as("no row loss, legacy included").hasSize((int) owned);
        assertThat(dataset.problems()).hasSize((int) ownedProblems);
        assertThat(dataset.results())
                .filteredOn(r -> r.evidenceVersion() == 0)
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.proof()).isEqualTo("LEGACY_CAPTURE_CONTRACT_NOT_ESTABLISHED");
                    assertThat(r.practiceVersion())
                            .as("the retained version marker survives")
                            .isNotNull();
                    assertThat(r.itemVersionRecorded()).isFalse();
                });
        assertThat(dataset.participants()).hasSize(1);
        assertThat(dataset.feedback()).hasSize(2);
        assertThat(dataset.feedback())
                .filteredOn(f -> f.state().equals("READY"))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.basis()).hasSize(1);
                    assertThat(f.decisions())
                            .extracting(ResearchDataset.Decision::action)
                            .containsExactly("WITHDRAW");
                    assertThat(f.responses())
                            .as("the same history without the Disagree, in the order the developer answered")
                            .extracting(ResearchDataset.Response::resolution, ResearchDataset.Response::usefulness)
                            .containsExactly(tuple("ADDRESSED", null), tuple(null, "UNHELPFUL"));
                });
        assertThat(dataset.feedback())
                .filteredOn(f -> f.state().equals("WITHHELD"))
                .singleElement()
                .satisfies(f -> assertThat(f.stopReason()).isEqualTo("NOT_SENT_AGAIN"));
        assertThat(json).doesNotContain("\"DISAGREE\"", "REACTED_DISAGREE");

        var header = disclosures.findById(released.disclosure().getId()).orElseThrow();
        assertThat(header.getContentSha256()).isEqualTo(ResearchDisclosureService.sha256(released.bytes()));
        assertThat(header.getResultCount()).isEqualTo((int) owned);
        assertThat(subjects.findForDisclosure(workspace, header.getId()))
                .singleElement()
                .satisfies(s -> {
                    assertThat(s.getAccountId()).isEqualTo(participant);
                    assertThat(s.getParticipantKey()).isEqualTo(released.keys().get(participant));
                    assertThat(s.getGrantDecisionId()).isNotNull();
                });
        assertThat(releaseAuditCount(header.getId())).isOne();
        String details = jdbc.queryForObject(
                "SELECT details FROM auth_event WHERE event_type='RESEARCH_DATASET_RELEASED'"
                        + " AND CAST(details AS jsonb)->>'disclosureId'=?",
                String.class,
                header.getId().toString());
        assertThat(details)
                .contains(header.getId().toString())
                .doesNotContain(released.keys().get(participant));
    }

    /** The row names no participant, so a refusal could concern a person who gave no consent, or outlive a removal. */
    @Test
    void shouldExportAPracticeWithARefusedObservationWithoutTheRefusal() {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(Objects.requireNonNull(course.account().getId()), true, at.minus(10, ChronoUnit.DAYS));
        var result = data.result(course, ResultOutcome.MET, at);
        // The first practice's result puts this review in the export. Only the second practice had a refusal.
        data.withheldAtCreation(course, result);
        var review = result.getReviewId();
        assertThat(jdbc.update("""
                        UPDATE review_practice SET status = 'DONE'
                        WHERE workspace_id = ? AND review_id = ? AND status = 'QUEUED'
                        """, workspace, review)).isOne();
        assertThat(jdbc.update("""
                        UPDATE review_item SET reason = 'met_on_incomplete_capture'
                        WHERE workspace_id = ? AND review_id = ? AND state = 'WITHHELD'
                        """, workspace, review)).isOne();

        assertThat(snapshot(workspace).rows().reviewPractices())
                .hasSize(2)
                .allSatisfy(row -> assertThat(row.reason()).isNull());
    }

    @Test
    void shouldKeepTheParticipantsResultWithoutLabellingTheOtherPersonsChoice() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        Result own = data.result(course, ResultOutcome.NOT_MET, at);
        var outsider = data.member(workspace);
        Result other = data.result(
                forPractice(outsider),
                ResultOutcome.NOT_MET,
                at.plusSeconds(30),
                at.plusSeconds(30),
                Objects.requireNonNull(own.getItemVersion()));
        reuse(own, other);

        ResearchSnapshot snapshot = snapshot(workspace);

        var released = authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS));
        assertThat(released.keys()).containsOnlyKeys(participant);
        var dataset = mapper.readValue(released.bytes(), ResearchDataset.class);
        assertThat(dataset.reviews()).hasSize(1);
        assertThat(mapper.readTree(released.bytes()).path("reviews").get(0).propertyNames())
                .containsExactlyInAnyOrder(
                        "key", "kind", "origin", "status", "orderedDate", "completedDate", "practices");
        assertThat(dataset.results()).hasSize(1);
    }

    @Test
    void shouldReleaseOnlyTheConsentedSequencesOfATwoPersonReview() {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long first = Objects.requireNonNull(course.account().getId());
        var second = data.member(workspace);
        long other = Objects.requireNonNull(second.getId());
        decide(first, true, at.minus(10, ChronoUnit.DAYS));
        decide(other, true, at.minus(10, ChronoUnit.DAYS));
        Result own = data.result(course, ResultOutcome.NOT_MET, at);
        Result shared = data.result(
                forPractice(second),
                ResultOutcome.MET,
                at.plusSeconds(30),
                at.plusSeconds(30),
                Objects.requireNonNull(own.getItemVersion()));
        reuse(own, shared);

        var released = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));
        var file = mapper.readTree(released.bytes());
        assertThat(released.keys()).containsOnlyKeys(first, other);
        assertThat(file.path("results").size()).isEqualTo(2);
        assertThat(file.path("reviews").size()).isPositive();
        for (var review : file.path("reviews")) {
            assertThat(review.propertyNames()).doesNotContain("subjectScope", "subjectParticipants", "usage");
            for (var run : review.path("practices")) {
                assertThat(run.propertyNames()).doesNotContain("assignments", "itemsListed", "listingComplete");
            }
        }
    }

    @Test
    void shouldRefuseOverlappingWindowsEvenAfterClosureButAllowAdjacentAndOtherWorkspaceReleases() {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(Objects.requireNonNull(course.account().getId()), true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        Instant useUntil = Instant.now().plus(30, ChronoUnit.DAYS);
        var released = release(workspace, useUntil);
        var id = released.disclosure().getId();
        assertThatThrownBy(() -> release(workspace, useUntil))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        write(() -> {
            recorder.close(
                    id,
                    ResearchDisclosure.Closure.DESTROYED,
                    Objects.requireNonNull(course.account().getId()),
                    Instant.now());
            return true;
        });

        var other = data.scenario();
        decide(Objects.requireNonNull(other.account().getId()), true, at.minus(10, ChronoUnit.DAYS));
        data.result(other, ResultOutcome.MET, at);
        release(Objects.requireNonNull(other.workspace().getId()), useUntil);

        Instant original = at;
        at = original.minus(1, ChronoUnit.DAYS);
        data.result(forPractice(course.account()), ResultOutcome.MET, at);
        assertThatThrownBy(() -> release(workspace, useUntil))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        at = original.minus(2, ChronoUnit.DAYS);
        data.result(forPractice(course.account()), ResultOutcome.MET, at);
        var adjacent = release(workspace, useUntil);
        assertThat(adjacent.disclosure().getWindowTo())
                .isEqualTo(released.disclosure().getWindowFrom());
    }

    @Test
    void shouldCommitOnlyOneOfTwoConcurrentReleasesOfTheSameWindow() throws Exception {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(Objects.requireNonNull(course.account().getId()), true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var snapshot = snapshot(workspace);
        Instant useUntil = Instant.now().plus(30, ChronoUnit.DAYS);
        var first = HeldTransaction.holdIn(
                new TransactionTemplate(transactions), jdbc, () -> authorize(snapshot, useUntil));
        var second = CompletableFuture.supplyAsync(() -> authorize(snapshot, useUntil));
        first.commitAfter(second);
        assertThatThrownBy(second::join)
                .hasCauseInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspace))
                .isOne();
    }

    @Test
    void shouldRefuseAReleaseThatWaitedWhileAnAdministratorReservedItsDays() throws Exception {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long administrator = Objects.requireNonNull(course.account().getId());
        decide(administrator, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var snapshot = snapshot(workspace);
        LocalDate day = LocalDate.ofInstant(at, ZoneOffset.UTC);
        var reservation = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> recorder.reserveDays(workspace, new Days(day, day), administrator));

        var release = CompletableFuture.supplyAsync(
                () -> authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS)));
        reservation.commitAfter(release);

        assertThatThrownBy(release::join)
                .hasCauseInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspace))
                .isZero();
    }

    @Test
    void shouldReleaseDaysThatAnAdministratorMadeAvailableWhileTheReleaseWaited() throws Exception {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long administrator = Objects.requireNonNull(course.account().getId());
        decide(administrator, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var snapshot = snapshot(workspace);
        LocalDate day = LocalDate.ofInstant(at, ZoneOffset.UTC);
        Days reserved = new Days(day, day);
        reserve(recorder, workspace, reserved, administrator);
        var narrowing = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> recorder.narrowReservedDays(workspace, reserved, List.of(), administrator));

        var release = CompletableFuture.supplyAsync(
                () -> authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS)));
        narrowing.commitAfter(release);

        assertThat(disclosures.findById(release.join().disclosure().getId())).isPresent();
    }

    @Test
    void shouldKeepTheReservedDaysWhenAChangeCannotBeAudited() {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long administrator = Objects.requireNonNull(course.account().getId());
        LocalDate day = LocalDate.ofInstant(at, ZoneOffset.UTC);
        Days reserved = new Days(day, day);
        var unaudited = new ResearchDisclosureRecorder(
                disclosures, subjects, consent, mock(AuditLog.class), journal, ANY_FLOOR, periods);

        assertThatThrownBy(() -> reserve(unaudited, workspace, reserved, administrator))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("503");
        assertThat(periods.overlaps(workspace, day, day.plusDays(1))).isFalse();

        reserve(recorder, workspace, reserved, administrator);
        assertThatThrownBy(() -> write(() -> {
                    unaudited.narrowReservedDays(workspace, reserved, List.of(), administrator);
                    return true;
                }))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("503");
        assertThat(periods.overlaps(workspace, day, day.plusDays(1))).isTrue();
    }

    private void reserve(ResearchDisclosureRecorder by, long workspace, Days days, long administrator) {
        write(() -> {
            by.reserveDays(workspace, days, administrator);
            return true;
        });
    }

    @Test
    void shouldRollBackTheReleaseAuditWithTheDisclosureAndProtectedMapping() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        ResearchSnapshot snapshot = snapshot(workspace);

        Released rolledBack = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            Released released = authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS));
            disclosures.flush();
            assertThat(releaseAuditCount(released.disclosure().getId())).isOne();
            status.setRollbackOnly();
            return released;
        }));

        UUID datasetId = rolledBack.disclosure().getId();
        assertThat(disclosures.findById(datasetId)).isEmpty();
        assertThat(subjects.findForDisclosure(workspace, datasetId)).isEmpty();
        assertThat(releaseAuditCount(datasetId)).isZero();
        var retry = authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS));
        assertThat(releaseAuditCount(retry.disclosure().getId())).isOne();
    }

    private long releaseAuditCount(UUID datasetId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM auth_event WHERE event_type='RESEARCH_DATASET_RELEASED'"
                        + " AND CAST(details AS jsonb)->>'disclosureId'=?",
                Long.class,
                datasetId.toString()));
    }

    private Scenario forPractice(Account developer) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                course.workspace().getId(),
                "research-" + UUID.randomUUID(),
                course.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                developer.getId()));
        return new Scenario(course.workspace(), developer, practice, course.item());
    }

    private void copyPracticeAssignment(Result own, Long practiceId, Long versionId) {
        jdbc.update(
                "INSERT INTO"
                        + " review_practice(review_id,workspace_id,practice_id,practice_version_id,status,items_listed,listing_complete,capture_decision,method,level)"
                        + " SELECT review_id,workspace_id,?,?,status,items_listed,listing_complete,capture_decision,method,level"
                        + " FROM review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?",
                practiceId,
                versionId,
                own.getWorkspaceId(),
                own.getReviewId(),
                own.getPracticeId());
    }

    private void reuse(Result own, Result prior) {
        copyPracticeAssignment(own, prior.getPracticeId(), Objects.requireNonNull(prior.getPracticeVersionId()));
        jdbc.update(
                "INSERT INTO"
                        + " review_item(workspace_id,review_id,practice_id,item_id,item_kind,item_path,item_version,state,result_id,detail)"
                        + " VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),?,'REUSED',?,jsonb_build_object('developerId',CAST(? AS bigint)))",
                own.getWorkspaceId(),
                own.getReviewId(),
                prior.getPracticeId(),
                prior.getItemId(),
                prior.getItemId(),
                own.getWorkspaceId(),
                prior.getItemId(),
                own.getWorkspaceId(),
                prior.getItemVersion(),
                prior.getId(),
                prior.getDeveloperId());
    }

    @Test
    void shouldOweNoRemovalForADeveloperWhoseOnlyResultLiesOutsideTheWindow() {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long a = Objects.requireNonNull(course.account().getId());
        var second = data.member(workspace);
        long b = Objects.requireNonNull(second.getId());
        decide(a, true, at.minus(10, ChronoUnit.DAYS));
        decide(b, true, at.minus(10, ChronoUnit.DAYS));
        Result own = data.result(course, ResultOutcome.NOT_MET, at);
        Result earlier = data.result(
                forPractice(second),
                ResultOutcome.MET,
                at.minus(30, ChronoUnit.DAYS),
                at.minus(30, ChronoUnit.DAYS),
                Objects.requireNonNull(own.getItemVersion()));
        // B's earlier result supports a reused assignment; its immutable facts stay on the original review.
        reuse(own, earlier);

        var released = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));
        assertThat(released.keys()).containsOnlyKeys(a);
        assertThat(subjects.findForDisclosure(workspace, released.disclosure().getId()))
                .extracting(ResearchDisclosureSubject::getAccountId)
                .containsExactly(a);
        assertThat(new String(released.bytes(), StandardCharsets.UTF_8))
                .doesNotContain("subjectScope", "subjectParticipants", "usage", "assignments", "itemsListed");
        decide(b, false, Instant.now());
        assertThat(write(() -> recorder.detectRemovals(Instant.now())))
                .filteredOn(
                        open -> open.datasetId().equals(released.disclosure().getId()))
                .singleElement()
                .satisfies(open -> assertThat(open.removals()).isEmpty());
    }

    /**
     * ADR 0125 decision 14 (#6211): one participant's only result and one left-out piece of feedback would be figures
     * about one person. The file carries no totals for the whole dataset, only the consented rows.
     */
    @Test
    void shouldReleaseNoTotalThatAFigureBelowFivePeopleCouldHide() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        Result current = data.result(course, ResultOutcome.NOT_MET, at);
        Result outside =
                data.result(forPractice(course.account()), ResultOutcome.NOT_MET, at.minus(5, ChronoUnit.DAYS));
        feedback(current, "kept");
        feedback(outside, "left out");

        var released = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));

        var file = mapper.readTree(released.bytes());
        assertThat(file.has("counts")).isFalse();
        assertThat(file.path("feedback").size()).isOne();
    }

    /** ADR 0141 decision 2, at the authorisation cut: below the floor nothing is recorded. */
    @Test
    void shouldRecordNothingWhenTheParticipantsAreFewerThanTheFloor() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        recorder = new ResearchDisclosureRecorder(
                disclosures, subjects, consent, audit, journal, new ResearchProperties(2), periods);

        assertThatThrownBy(() -> release(workspace, Instant.now().plus(30, ChronoUnit.DAYS)))
                .isInstanceOf(ResearchTooFewParticipantsException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspace))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure_subject WHERE workspace_id=?", Long.class, workspace))
                .isZero();
    }

    /**
     * The participants are counted under the locks of the consent re-check: a withdrawal after the snapshot cannot
     * leave a released dataset below the floor, because it refuses the release.
     */
    @Test
    void shouldRefuseAsAConsentChangeWhenAWithdrawalWouldTakeTheReleaseBelowTheFloor() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var second = data.member(workspace);
        long secondId = Objects.requireNonNull(second.getId());
        decide(secondId, true, at.minus(10, ChronoUnit.DAYS));
        data.result(forPractice(second), ResultOutcome.NOT_MET, at);
        recorder = new ResearchDisclosureRecorder(
                disclosures, subjects, consent, audit, journal, new ResearchProperties(2), periods);
        ResearchSnapshot snapshot = snapshot(workspace);

        decide(secondId, false, Instant.now());

        // The locked grant re-check refuses first, so the floor never counts a withdrawn participant.
        assertThatThrownBy(() -> authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS)))
                .isInstanceOf(ResponseStatusException.class)
                .isNotInstanceOf(ResearchTooFewParticipantsException.class)
                .hasMessageContaining("Nothing was released");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspace))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure_subject WHERE workspace_id=?", Long.class, workspace))
                .isZero();
    }

    /**
     * Here a person's only row in the window is feedback with incomplete support, and no exported review names them,
     * so they are not a participant and the release does not re-check their grant under its locks. No released figure
     * may describe them.
     */
    @Test
    void shouldNotCountAnExcludedRowOfAPersonWhoWithdrewAfterTheSnapshot() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var excludedOnly = data.member(workspace);
        long excludedOnlyId = Objects.requireNonNull(excludedOnly.getId());
        decide(excludedOnlyId, true, at.minus(10, ChronoUnit.DAYS));
        // The support lies outside the window, so the feedback in the window is excluded, not exported.
        Result outside = data.result(forPractice(excludedOnly), ResultOutcome.NOT_MET, at.minus(5, ChronoUnit.DAYS));
        feedback(outside, "excluded");
        ResearchSnapshot snapshot = snapshot(workspace);

        decide(excludedOnlyId, false, Instant.now());

        var released = authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS));
        assertThat(released.keys()).containsOnlyKeys(participant);
        assertThat(mapper.readTree(released.bytes()).has("counts")).isFalse();
        assertThat(released.disclosure().getFeedbackExcludedCount()).isZero();
    }

    @Test
    void shouldRefuseReleaseWhenTheGrantChangedAfterTheSnapshotEvenIfGivenAgain() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        ResearchSnapshot snapshot = snapshot(workspace);

        decide(participant, false, Instant.now());
        decide(participant, true, Instant.now().plusSeconds(1));

        assertThatThrownBy(() -> authorize(snapshot, Instant.now().plus(30, ChronoUnit.DAYS)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Nothing was released");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspace))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM research_disclosure_subject WHERE workspace_id=?", Long.class, workspace))
                .isZero();
    }

    @Autowired
    private List<PersonDataCatalog> personDataCatalogs;

    @Test
    void shouldKeepAProtectedRecoveryReceiptWhenAClosedReleaseDisappearsFromAnExistingPreview() {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long participant = Objects.requireNonNull(course.account().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.MET, at);
        var dataset = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS))
                .disclosure()
                .getId();
        var journalStore = TestDataOwner.contributors(personDataCatalogs).stream()
                .filter(store -> store.store().equals("privacy_journal"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(participant, List.of(), List.of());
        var preview = journalStore.select(scope);
        assertThat(PersonDataBundles.records(journalStore, preview, scope))
                .extracting(entry -> entry.path("entry_id").asString())
                .contains(dataset.toString());

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            recorder.close(dataset, ResearchDisclosure.Closure.DESTROYED, participant, Instant.now());
            status.setRollbackOnly();
        });
        assertThat(PersonDataBundles.records(journalStore, preview, scope))
                .extracting(entry -> entry.path("entry_id").asString())
                .contains(dataset.toString());

        committed(() -> recorder.close(dataset, ResearchDisclosure.Closure.DESTROYED, participant, Instant.now()));

        assertThat(PersonDataBundles.records(journalStore, preview, scope))
                .extracting(entry -> entry.path("entry_id").asString())
                .doesNotContain(dataset.toString());
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_array_length(refs->'subjectLinks') FROM privacy_journal WHERE entry_id=?",
                        Integer.class,
                        dataset))
                .isEqualTo(1);
    }

    @Test
    void shouldOweRemovalAfterWithdrawalAndRegrantAndKeepTheKeyThroughErasure() {
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long withdrawing = Objects.requireNonNull(course.account().getId());
        decide(withdrawing, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var erasedAccount = data.member(workspace);
        long erased = Objects.requireNonNull(erasedAccount.getId());
        decide(erased, true, at.minus(10, ChronoUnit.DAYS));
        data.result(
                new Scenario(course.workspace(), erasedAccount, course.practice(), course.item()),
                ResultOutcome.MET,
                at);
        Released released = release(workspace, Instant.now().plus(365, ChronoUnit.DAYS));
        UUID dataset = released.disclosure().getId();
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_array_length(refs->'subjectLinks') FROM privacy_journal WHERE entry_id=?",
                        Integer.class,
                        dataset))
                .isEqualTo(2);

        decide(withdrawing, false, Instant.now());
        decide(withdrawing, true, Instant.now().plusSeconds(1));
        jdbc.update("UPDATE consent_decision SET account_id=NULL WHERE account_id=?", erased);
        jdbc.update("UPDATE account SET status='DELETED' WHERE id=?", erased);
        write(() -> {
            accountErasure.eraseAccount(erased);
            return true;
        });

        assertThat(snapshot(workspace).grants()).doesNotContainKey(erased);

        var manifest = write(() -> recorder.detectRemovals(Instant.now()));
        assertThat(manifest).singleElement().satisfies(open -> {
            assertThat(open.datasetId()).isEqualTo(dataset);
            assertThat(open.useExpired()).isFalse();
            assertThat(open.removals())
                    .extracting(
                            ResearchDisclosureRecorder.Obligation::participantKey,
                            ResearchDisclosureRecorder.Obligation::reason)
                    .containsExactlyInAnyOrder(
                            Tuple.tuple(
                                    released.keys().get(withdrawing),
                                    ResearchDisclosureSubject.RemovalReason.CONSENT_WITHDRAWN),
                            Tuple.tuple(
                                    released.keys().get(erased),
                                    ResearchDisclosureSubject.RemovalReason.ACCOUNT_ERASED));
        });

        String withdrawnKey = Objects.requireNonNull(released.keys().get(withdrawing));
        assertThat(jdbc.queryForList("""
            SELECT refs->>'rowKey'
            FROM privacy_journal
            WHERE kind='RESEARCH_REMOVAL_OWED' AND refs->>'datasetId'=?
            """, String.class, dataset.toString()))
                .containsExactlyInAnyOrder(
                        withdrawnKey, Objects.requireNonNull(released.keys().get(erased)));
        var removedAt = Instant.now();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            recorder.recordRemoved(dataset, List.of(withdrawnKey), withdrawing, removedAt);
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForList("""
            SELECT entry_id FROM privacy_journal WHERE kind='RESEARCH_REMOVAL_RECORDED' AND refs->>'datasetId'=?
            """, UUID.class, dataset.toString())).isEmpty();
        assertThat(subjects.findForDisclosure(workspace, dataset))
                .filteredOn(subject -> subject.getParticipantKey().equals(withdrawnKey))
                .singleElement()
                .satisfies(subject -> {
                    assertThat(subject.getAccountId()).isEqualTo(withdrawing);
                    assertThat(subject.getRemovedAt()).isNull();
                });

        write(() -> recorder.recordRemoved(dataset, List.of(withdrawnKey), withdrawing, removedAt));
        assertThat(jdbc.queryForList("""
            SELECT refs::text FROM privacy_journal WHERE kind='RESEARCH_REMOVAL_RECORDED' AND refs->>'datasetId'=?
            """, String.class, dataset.toString()))
                .singleElement()
                .satisfies(refs -> assertThat(mapper.readTree(Objects.requireNonNull(refs)))
                        .isEqualTo(mapper.valueToTree(Map.of(
                                "datasetId", dataset, "rowKeys", List.of(withdrawnKey), "removedAt", removedAt))));
        assertThat(subjects.findForDisclosure(workspace, dataset))
                .filteredOn(s -> s.getParticipantKey().equals(withdrawnKey))
                .singleElement()
                .satisfies(s -> {
                    assertThat(s.getAccountId()).isNull();
                    assertThat(s.getGrantDecisionId()).isNull();
                    assertThat(s.getRemovedAt()).isNotNull();
                });
        assertThatThrownBy(() ->
                        write(() -> recorder.recordRemoved(dataset, List.of(withdrawnKey), withdrawing, Instant.now())))
                .isInstanceOf(ResponseStatusException.class);
        var purge = new ResearchDisclosureWorkspacePurge(disclosures);
        assertThatThrownBy(() -> purge.verifyQuiescent(workspace)).isInstanceOf(WorkspacePurgeBlockedException.class);

        var closedAt = Instant.now();
        write(() -> {
            recorder.close(dataset, ResearchDisclosure.Closure.DESTROYED, withdrawing, closedAt);
            return true;
        });
        assertThat(jdbc.queryForList("""
            SELECT refs::text FROM privacy_journal WHERE kind='RESEARCH_MAPPING_ERASED' AND refs->>'datasetId'=?
            """, String.class, dataset.toString()))
                .singleElement()
                .satisfies(refs -> assertThat(mapper.readTree(Objects.requireNonNull(refs)))
                        .isEqualTo(mapper.valueToTree(
                                Map.of("datasetId", dataset, "closure", "DESTROYED", "closedAt", closedAt))));
        assertThat(subjects.findForDisclosure(workspace, dataset)).isEmpty();
        assertThat(disclosures.findById(dataset).orElseThrow().getClosure())
                .isEqualTo(ResearchDisclosure.Closure.DESTROYED);
        purge.verifyQuiescent(workspace);
        assertThat(write(() -> recorder.detectRemovals(Instant.now()))).isEmpty();
    }

    @Test
    void shouldUnlinkSubjectsInTheSameOrderAsTheRemovalCheck() throws Exception {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var oldest = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));
        at = at.plus(2, ChronoUnit.DAYS);
        data.result(forPractice(course.account()), ResultOutcome.MET, at.minusSeconds(60));
        var newest = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));
        UUID firstDataset = oldest.disclosure().getId();
        UUID secondDataset = newest.disclosure().getId();
        var first = UUID.fromString("ffffffff-0000-4000-8000-000000000001");
        var second = UUID.fromString("00000000-0000-4000-8000-000000000002");
        jdbc.update("UPDATE research_disclosure SET created_at=? WHERE id=?", Timestamp.from(at), firstDataset);
        jdbc.update(
                "UPDATE research_disclosure SET created_at=? WHERE id=?",
                Timestamp.from(at.plusSeconds(1)),
                secondDataset);
        jdbc.update("UPDATE research_disclosure_subject SET id=? WHERE disclosure_id=?", first, firstDataset);
        jdbc.update("UPDATE research_disclosure_subject SET id=? WHERE disclosure_id=?", second, secondDataset);
        var subject = subjects.findForDisclosure(workspace, firstDataset).getFirst();
        long grant = Objects.requireNonNull(subject.getGrantDecisionId());

        var check = HeldTransaction.holdIn(new TransactionTemplate(transactions), jdbc, () -> {
            assertThat(subjects.requireRemoval(
                            workspace, first, participant, grant, "CONSENT_WITHDRAWN", Instant.now()))
                    .isOne();
            journal.record(
                    first,
                    PrivacyJournalKind.RESEARCH_REMOVAL_OWED,
                    Map.of(
                            "datasetId",
                            firstDataset,
                            "rowKey",
                            subject.getParticipantKey(),
                            "reason",
                            "CONSENT_WITHDRAWN"));
        });
        var erasure = CompletableFuture.runAsync(() -> committed(() -> erase(participant)));

        check.commitAfter(
                erasure,
                () -> assertThat(write(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT id FROM research_disclosure_subject WHERE id=? FOR UPDATE NOWAIT",
                                UUID.class,
                                second))))
                        .as("while erasure waits for the oldest disclosure, the newer subject remains unlocked")
                        .isEqualTo(second));
        erasure.get(20, TimeUnit.SECONDS);

        assertThat(jdbc.queryForList("""
            SELECT entry_id FROM privacy_journal WHERE kind='RESEARCH_REMOVAL_OWED' AND entry_id IN (?,?)
            """, UUID.class, first, second)).containsExactlyInAnyOrder(first, second);
        assertThat(jdbc.queryForList("""
            SELECT id FROM research_disclosure_subject WHERE id IN (?,?) AND account_id IS NULL
            """, UUID.class, first, second)).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void shouldKeepAnErasureThatCommitsDuringTheRemovalCheckAndNeverLinkTheAccountAgain() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        Released released = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));
        UUID dataset = released.disclosure().getId();
        String key = Objects.requireNonNull(released.keys().get(participant));
        // The check reads a withdrawal; the account is erased before the check writes.
        decide(participant, false, Instant.now());
        AtomicReference<String> erased = new AtomicReference<>();
        var ledger = new CommitAfterStandingRead(consent, () -> {
            committed(() -> erase(participant));
            erased.set(subjectRow(dataset));
        });
        var checking = new ResearchDisclosureRecorder(
                disclosures, subjects, ledger, audit, mock(PrivacyJournal.class), ANY_FLOOR, periods);

        var manifest = write(() -> checking.detectRemovals(Instant.now()));

        assertThat(erased.get()).as("the erasure committed while the check ran").isNotNull();
        assertThat(subjectRow(dataset))
                .as("the check writes nothing over the erasure")
                .isEqualTo(erased.get());
        assertThat(subjects.findForDisclosure(workspace, dataset))
                .singleElement()
                .satisfies(s -> {
                    assertThat(s.getAccountId()).isNull();
                    assertThat(s.getRemovalReason()).isEqualTo(ResearchDisclosureSubject.RemovalReason.ACCOUNT_ERASED);
                    assertThat(s.getRemovedAt()).isNull();
                });
        assertThat(manifest)
                .singleElement()
                .satisfies(open -> assertThat(open.removals())
                        .extracting(
                                ResearchDisclosureRecorder.Obligation::participantKey,
                                ResearchDisclosureRecorder.Obligation::reason)
                        .containsExactly(Tuple.tuple(key, ResearchDisclosureSubject.RemovalReason.ACCOUNT_ERASED)));
    }

    @Test
    void shouldKeepAReceiptThatCommitsDuringTheRemovalCheckWithItsFirstReasonAndNoLink() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        Released released = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));
        UUID dataset = released.disclosure().getId();
        String key = Objects.requireNonNull(released.keys().get(participant));
        decide(participant, false, Instant.now());
        Instant owedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant removedAt = owedAt.plusSeconds(1);
        // Before this check writes, another check records the withdrawal and the operator records the key as removed.
        AtomicReference<String> receipted = new AtomicReference<>();
        var ledger = new CommitAfterStandingRead(consent, () -> {
            committed(() -> recorder.detectRemovals(owedAt));
            committed(() -> recorder.recordRemoved(dataset, List.of(key), participant, removedAt));
            receipted.set(subjectRow(dataset));
        });
        var checking = new ResearchDisclosureRecorder(
                disclosures, subjects, ledger, audit, mock(PrivacyJournal.class), ANY_FLOOR, periods);

        var manifest = write(() -> checking.detectRemovals(removedAt.plusSeconds(1)));

        assertThat(receipted.get())
                .as("the receipt committed while the check ran")
                .isNotNull();
        assertThat(subjects.findForDisclosure(workspace, dataset))
                .singleElement()
                .satisfies(s -> {
                    assertThat(s.getAccountId()).isNull();
                    assertThat(s.getGrantDecisionId()).isNull();
                    assertThat(s.getRemovalReason())
                            .isEqualTo(ResearchDisclosureSubject.RemovalReason.CONSENT_WITHDRAWN);
                    assertThat(s.getRemovalRequiredAt())
                            .as("the first date stays")
                            .isEqualTo(owedAt);
                    assertThat(s.getRemovedAt()).isEqualTo(removedAt);
                });
        assertThat(subjectRow(dataset))
                .as("the check restores neither the link nor an open removal")
                .isEqualTo(receipted.get());
        assertThat(manifest).singleElement().satisfies(open -> {
            assertThat(open.datasetId()).isEqualTo(dataset);
            assertThat(open.removals()).isEmpty();
        });
    }

    /** One account erasure, as the existing erasure path leaves the ledger, the account and the mapping. */
    private void erase(long accountId) {
        jdbc.update("UPDATE consent_decision SET account_id=NULL WHERE account_id=?", accountId);
        jdbc.update("UPDATE account SET status='DELETED' WHERE id=?", accountId);
        accountErasure.eraseAccount(accountId);
    }

    /** Commits on its own connection, as a concurrent request would, while a caller's transaction stays open. */
    private void committed(Runnable work) {
        var template = new TransactionTemplate(transactions);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> work.run());
    }

    private String subjectRow(UUID dataset) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT to_jsonb(s)::text FROM research_disclosure_subject s WHERE s.disclosure_id=?",
                String.class,
                dataset));
    }

    /**
     * The real consent ledger. Right after the first standing read, so between the removal check's read of the
     * subject rows and its write, one concurrent writer runs and commits.
     */
    private static final class CommitAfterStandingRead implements ResearchParticipationQuery {
        private final ResearchParticipationQuery ledger;
        private @Nullable Runnable concurrent;

        private CommitAfterStandingRead(ResearchParticipationQuery ledger, Runnable concurrent) {
            this.ledger = ledger;
            this.concurrent = concurrent;
        }

        @Override
        public Map<Long, GrantStanding> grantStandings(Map<Long, Long> grantDecisionIds) {
            Map<Long, GrantStanding> standings = ledger.grantStandings(grantDecisionIds);
            Runnable writer = concurrent;
            concurrent = null;
            if (writer != null) writer.run();
            return standings;
        }

        @Override
        public Optional<String> researchOrganization() {
            return ledger.researchOrganization();
        }

        @Override
        public boolean participates(long accountId) {
            return ledger.participates(accountId);
        }

        @Override
        public Optional<ResearchQuestion> currentQuestion() {
            return ledger.currentQuestion();
        }

        @Override
        public Map<Long, Long> currentGrants(Collection<Long> accountIds) {
            return ledger.currentGrants(accountIds);
        }

        @Override
        public Map<Long, Long> lockCurrentGrants(Collection<Long> accountIds) {
            return ledger.lockCurrentGrants(accountIds);
        }
    }

    @Test
    void shouldListExpiredUseForClosureWithoutDroppingTheMapping() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        Instant useUntil = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(30, ChronoUnit.DAYS);
        UUID dataset = release(workspace, useUntil).disclosure().getId();

        assertThat(write(() -> recorder.detectRemovals(useUntil.minusSeconds(1))))
                .singleElement()
                .satisfies(open -> {
                    assertThat(open.datasetId()).isEqualTo(dataset);
                    assertThat(open.useExpired()).isFalse();
                    assertThat(open.removals()).isEmpty();
                });
        assertThat(write(() -> recorder.detectRemovals(useUntil)))
                .singleElement()
                .satisfies(open -> {
                    assertThat(open.useExpired()).isTrue();
                    assertThat(open.removals()).isEmpty();
                });
        assertThat(subjects.findForDisclosure(workspace, dataset)).hasSize(1);
    }

    @Test
    void shouldListAnOrdinaryOpenDisclosureUntilItIsClosedEarly() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        Instant useUntil = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(30, ChronoUnit.DAYS);
        UUID dataset = release(workspace, useUntil).disclosure().getId();

        assertThat(write(() -> recorder.detectRemovals(Instant.now())))
                .singleElement()
                .satisfies(open -> {
                    assertThat(open.datasetId()).isEqualTo(dataset);
                    assertThat(open.workspaceId()).isEqualTo(workspace);
                    assertThat(open.useUntil()).isEqualTo(useUntil);
                    assertThat(open.useExpired()).isFalse();
                    assertThat(open.removals()).isEmpty();
                });
        assertThat(subjects.findForDisclosure(workspace, dataset))
                .singleElement()
                .satisfies(subject -> {
                    assertThat(subject.getRemovalRequiredAt()).isNull();
                    assertThat(subject.getRemovedAt()).isNull();
                });

        write(() -> {
            recorder.close(dataset, ResearchDisclosure.Closure.DESTROYED, participant, Instant.now());
            return true;
        });
        assertThat(write(() -> recorder.detectRemovals(Instant.now()))).isEmpty();
        assertThat(disclosures.findById(dataset).orElseThrow().getClosure())
                .isEqualTo(ResearchDisclosure.Closure.DESTROYED);
        assertThat(subjects.findForDisclosure(workspace, dataset)).isEmpty();
    }

    @Test
    void shouldKeepRemovalAndClosureAvailableAfterTheResearchProgramIsRemoved() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        var released = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS));
        UUID dataset = released.disclosure().getId();
        String key = Objects.requireNonNull(released.keys().get(participant));
        var noProgram = ResearchConsentTestSupport.forOrganization(context, "");
        assertThat(noProgram.currentQuestion()).isEmpty();
        var remaining = new ResearchDisclosureRecorder(
                disclosures, subjects, noProgram, audit, mock(PrivacyJournal.class), ANY_FLOOR, periods);

        assertThat(write(() -> remaining.detectRemovals(Instant.now())))
                .singleElement()
                .satisfies(open -> assertThat(open.removals())
                        .extracting(
                                ResearchDisclosureRecorder.Obligation::participantKey,
                                ResearchDisclosureRecorder.Obligation::reason)
                        .containsExactly(Tuple.tuple(key, ResearchDisclosureSubject.RemovalReason.QUESTION_CHANGED)));
        assertThat(write(() -> remaining.recordRemoved(dataset, List.of(key), participant, Instant.now())))
                .isOne();
        assertThat(write(() -> remaining.detectRemovals(Instant.now())))
                .singleElement()
                .satisfies(open -> {
                    assertThat(open.datasetId()).isEqualTo(dataset);
                    assertThat(open.removals()).isEmpty();
                });
        write(() -> {
            remaining.close(dataset, ResearchDisclosure.Closure.ANONYMIZED, participant, Instant.now());
            return true;
        });
        assertThat(write(() -> remaining.detectRemovals(Instant.now()))).isEmpty();
        assertThat(subjects.findForDisclosure(workspace, dataset)).isEmpty();
    }

    @Test
    void shouldRejectASubjectWhoseWorkspaceDiffersFromItsDisclosure() {
        long participant = Objects.requireNonNull(course.account().getId());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long grant = decide(participant, true, at.minus(10, ChronoUnit.DAYS));
        data.result(course, ResultOutcome.NOT_MET, at);
        UUID dataset = release(workspace, Instant.now().plus(30, ChronoUnit.DAYS))
                .disclosure()
                .getId();
        long otherWorkspace = Objects.requireNonNull(data.scenario().workspace().getId());

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO"
                                + " research_disclosure_subject(id,disclosure_id,workspace_id,account_id,participant_key,grant_decision_id)"
                                + " VALUES (?,?,?,?,?,?)",
                        UUID.randomUUID(),
                        dataset,
                        otherWorkspace,
                        participant,
                        "p_" + "a".repeat(26),
                        grant))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
