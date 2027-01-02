package de.tum.cit.aet.hephaestus.accounts.privacy.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.StoredPersonDataRequest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** An erasure freezes the Checks that quote another person. A ready account export must reflect that change. */
class ErasurePendingAccountExportIntegrationTest extends AbstractWorkspaceIntegrationTest
        implements EmptyConversationHistory {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String DERIVED = "Pin the base image by digest in the release workflow.";

    private static final String OWN = "Name each test after the behaviour it checks.";
    private static final String RESPONSE = "I pinned it.";

    @Autowired
    private PersonDataService personData;

    @Autowired
    private EntityManager entities;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private FeedbackExportAdapter feedbackExport;

    @Autowired
    private ExportRunner runner;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private AccountExportWriter writer;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long teammate;
    private long administrator;
    private PersonIdentity erased;
    private ReviewCheck copyingCheck;
    private UUID derived;
    private UUID own;

    @BeforeEach
    void setUpTeammateFeedback() {
        var developer = persistUser("export-pending-teammate");
        workspace = createWorkspace("export-pending", "Hephaestus", "export-pending-org", AccountType.ORG, developer);
        teammate = accountId(developer);
        administrator =
                Objects.requireNonNull(persistOrganizationAdmin("Administrator").getId());
        var provider = gitProviderRepository.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://export-pending.example"));
        userRepository.saveAndFlush(TestUserFactory.createUser(5622L, "erased-developer", provider));
        erased = new PersonIdentity(Objects.requireNonNull(provider.getId()), "5622", null);

        var copying = modelFixtures.work(workspace, "export-pending-practice", "github.pull_request", 56_221L);
        copyingCheck = modelFixtures.checkWithProblem(copying, teammate, "Derived check", DERIVED);
        // Admission records the people that a copying check's receipt names as the check's own copied identities.
        modelFixtures.copied(
                copyingCheck, new PersonCopyIdentity("GITLAB", Objects.requireNonNull(provider.getId()), "5622", null));
        derived = data.commentAt(copyingCheck, AT);
        response(derived, RESPONSE, AT.plusSeconds(20));

        var unrelated = modelFixtures.work(workspace, "export-pending-own", "github.pull_request", 56_222L);
        own = data.commentAt(modelFixtures.checkWithProblem(unrelated, teammate, "Own check", OWN), AT.plusSeconds(1));
        // A later time, so the export orders the two responses the same way in every run.
        response(own, "Done.", AT.plusSeconds(21));
    }

    enum Active {
        ERASING,
        FAILED
    }

    @ParameterizedTest
    @EnumSource(Active.class)
    void shouldLeaveOutTheTextOfFrozenFeedbackWhileTheErasureIsActive(Active state) {
        UUID request = admit();
        assertThat(request(request).getSelectionsJson())
                .as("the erasure froze the Check through its copied identity")
                .contains(copyingCheck.getId().toString());
        if (state == Active.FAILED) fail(request);

        var received = received();

        assertThat(received)
                .extracting(FeedbackExportAdapter.Received::findingId)
                .containsExactly(derived, own);
        assertThat(received.getFirst()).satisfies(row -> {
            assertThat(row.deliveredAt()).isEqualTo(AT);
            assertThat(row.withdrawn()).isFalse();
        });
        assertThat(received.getLast().deliveredAt()).isEqualTo(AT.plusSeconds(1));
        assertThat(owned(() -> feedbackExport.responses(teammate)))
                .extracting(FeedbackExportAdapter.Response::findingIds, FeedbackExportAdapter.Response::comment)
                .as("the teammate's responses are the teammate's own words")
                .containsExactly(tuple(List.of(derived), RESPONSE), tuple(List.of(own), "Done."));
        assertThat(mapper.writeValueAsString(received)).doesNotContain(DERIVED, OWN);
    }

    @Test
    void shouldExpireOnlyTheRecipientsExportOnWithdrawalAndRedaction() {
        long reader = member(workspace, "receipt-reader");
        long untouched = readyExport(reader);
        long first = readyExport(teammate);
        data.removeComment(copyingCheck, derived);
        assertExpired(first, teammate);
        long second = readyExport(teammate);
        assertThat(payload(second, teammate)).contains(RESPONSE);
        jdbc.update(
                "UPDATE feedback_response SET comment='[erased]' WHERE workspace_id=? AND finding_version_id=?",
                workspace.getId(),
                derived);
        assertExpired(second, teammate);
        assertThat(read(untouched, reader).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    @Test
    void shouldKeepTheWithdrawalOfFrozenFeedback() {
        data.removeComment(copyingCheck, derived);
        fail(admit());

        assertThat(received())
                .filteredOn(row -> row.findingId().equals(derived))
                .singleElement()
                .satisfies(row -> assertThat(row.withdrawn()).isTrue());
    }

    @Test
    void shouldExpireTheReadyExportWhenAnAdministratorAdmitsTheErasure() {
        long ready = readyExport(teammate);
        assertThat(payload(ready, teammate)).contains(derived.toString(), DERIVED, OWN);

        admit();

        assertExpired(ready, teammate);
        long fresh = readyExport(teammate);
        assertFrozen(fresh);
    }

    @Test
    void shouldCloseThePersonsOwnReadyExportWhenTheirErasureStarts(@Autowired AccountExportService downloads) {
        long leaver = member(workspace, "leaver");
        long ready = readyExport(leaver);
        var act = PersonActFixture.self(leaver);
        assertThat(downloads.downloadPayload(ready, act)).isPresent();
        UUID request =
                personData.preview(administrator, leaver, List.of()).request().getId();

        personData.requestErasure(request, administrator, true, false);

        assertThat(request(request).getState()).as("no store is erased yet").isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(downloads.downloadPayload(ready, act)).isEmpty();
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> downloads.requestExport(act))
                .satisfies(refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    /** Row 7: a self-service deletion inserts its request as erasing, and that insert expires the export too. */
    @Test
    void shouldExpireTheReadyExportWhenASelfServiceDeletionInsertsAnErasingRequest() {
        long ready = readyExport(teammate);
        var preview = personData.preview(administrator, null, List.of(erased));
        // The rows that the admission of this preview selects, without its request.
        String selections = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            status.setRollbackOnly();
            var id = preview.request().getId();
            personData.requestErasure(id, administrator, true, false);
            return personData.get(id).request().getSelectionsJson();
        }));

        var inserted = new StoredPersonDataRequest();
        inserted.setScopeJson(preview.request().getScopeJson());
        inserted.setSelectionsJson(selections);
        inserted.setCountsJson(preview.request().getCountsJson());
        inserted.startErasure(null);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> entities.persist(inserted));

        assertExpired(ready, teammate);
    }

    @Test
    void shouldKeepTheReadyExportOfAnUnrelatedAccount() {
        long reader = member(workspace, "another-reader");
        long ready = readyExport(reader);
        admit();
        assertThat(read(ready, reader).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    /** Row 9: resuming a stopped erasure expires again what was exported while it was stopped, and fails nothing. */
    @Test
    void shouldExpireAnExportBuiltWhileStoppedWhenTheErasureResumes() {
        UUID request = admit();
        fail(request);
        long whileStopped = readyExport(teammate);
        assertFrozen(whileStopped);

        personData.requestErasure(request, administrator, true, false);

        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertExpired(whileStopped, teammate);
    }

    /** A generation that read the text before the admission publishes first; the admission's commit expires it. */
    @Test
    void shouldExpireWhatAGenerationPublishesWhileTheAdmissionWaitsForIt() throws Exception {
        long exportId = seedExport(teammate);
        var preview = personData.preview(administrator, null, List.of(erased));
        UUID request = preview.request().getId();
        var read = new CompletableFuture<Integer>();
        var publish = new CompletableFuture<Void>();
        var pausing = mock(ExportRunner.class);
        when(pausing.render(teammate)).thenAnswer(call -> {
            var file = runner.render(teammate);
            read.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            publish.join();
            return file;
        });

        var generation = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> worker(pausing).generate(exportId, teammate)));
        CompletableFuture<Void> admission;
        try {
            int workerPid = read.get(30, TimeUnit.SECONDS);
            admission = CompletableFuture.runAsync(
                    OrganizationJobs.capture(() -> personData.requestErasure(request, administrator, true, false)));
            awaitBlockedBy(workerPid, admission);
            assertThat(admission).isNotDone();
        } finally {
            publish.complete(null);
        }
        generation.get(30, TimeUnit.SECONDS);
        admission.get(30, TimeUnit.SECONDS);

        assertExpired(exportId, teammate);
    }

    /** An admission that holds the fence first makes a generation read after it commits, so it leaves out the text. */
    @Test
    void shouldReadAfterAnOpenAdmissionForAnExportGeneratedDuringIt() throws Exception {
        var preview = personData.preview(administrator, null, List.of(erased));
        UUID request = preview.request().getId();
        var admission = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, () -> {
            personData.requestErasure(request, administrator, true, false);
            entities.flush();
        });
        long exportId = seedExport(teammate);
        var generation =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> worker.generate(exportId, teammate)));
        admission.commitAfter(generation, () -> assertThat(generation).isNotDone());
        generation.get(30, TimeUnit.SECONDS);

        assertThat(read(exportId, teammate).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertFrozen(exportId);
    }

    /**
     * The teammate's Mentor can repeat the erased person's work. While the runtime cannot hear of the erasure, the export
     * is refused or leaves the answer out.
     */
    @ParameterizedTest
    @EnumSource(Active.class)
    void shouldNotExportWhatAMentorRepeatsWhileTheErasureIsStopped(Active state) {
        workOfTheErasedPerson();
        var sessions = new SessionStores(runtime, mapper);
        sessions.saidNow(workspace.getId(), teammate);
        personData.preview(administrator, null, List.of(erased));
        assertThat(currentExport())
                .as("a preview erases nothing")
                .contains(SessionStores.REPEATED, SessionStores.UNRELATED);

        sessions.pause(true);
        UUID request = admit();
        if (state == Active.FAILED) fail(request);

        assertThat(currentExport()).doesNotContain(SessionStores.REPEATED);

        sessions.pause(false);
        if (state == Active.FAILED) personData.requestErasure(request, administrator, true, false);
        personData.run(request);
        assertThat(sessions.of(workspace.getId(), teammate)).containsExactly(SessionStores.UNRELATED);
        // Nothing can take back the comment of the fixture, so its place appears during the erasure.
        assertThat(personData.get(request).late()).hasSize(1);
        personData.requestErasure(request, administrator, true, false);
        personData.run(request);
        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(currentExport()).contains(SessionStores.UNRELATED).doesNotContain(SessionStores.REPEATED);
    }

    /**
     * No reader has feedback, so only their Mentor can carry the erased person's words. A Mentor that looked at nothing
     * loses its export too, because the admission does not wait for the runtime to tell the two apart.
     */
    @Test
    void shouldExpireTheReadyExportsOfTheWorkspaceAtTheAdmissionWhenTheRuntimeIsAway() {
        workOfTheErasedPerson();
        var sessions = new SessionStores(runtime, mapper);
        long reader = member(workspace, "export-pending-reader");
        long quiet = member(workspace, "export-pending-quiet");
        var owner = persistUser("export-pending-elsewhere");
        var other = createWorkspace("export-elsewhere", "Elsewhere", "export-elsewhere-org", AccountType.ORG, owner);
        long outsider = member(other, "export-pending-outsider");
        long withoutMentor = member(workspace, "export-pending-no-mentor");
        sessions.saidNow(workspace.getId(), reader);
        sessions.saidNothingOfASource(workspace.getId(), quiet);
        sessions.saidNow(other.getId(), outsider);
        long ofReader = readyExport(reader);
        long ofQuiet = readyExport(quiet);
        long ofOutsider = readyExport(outsider);
        long ofNoMentor = readyExport(withoutMentor);

        sessions.pause(true);
        admit();

        assertExpired(ofReader, reader);
        assertExpired(ofQuiet, quiet);
        assertThat(read(ofOutsider, outsider).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(read(ofNoMentor, withoutMentor).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    private long member(Workspace of, String login) {
        var user = persistUser(login);
        ensureMembership(of, user, Membership.WorkspaceRole.MEMBER);
        return accountId(user);
    }

    /** The erased person worked in this workspace before the Mentors looked. */
    private void workOfTheErasedPerson() {
        var provider = gitProviderRepository.findById(erased.serverId()).orElseThrow();
        var author = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM provider_user WHERE server_id=? AND native_number=5622",
                Long.class,
                erased.serverId()));
        var project = StoredWorkFixtures.place(jdbc, provider, "team/export", 5622L, "PRIVATE");
        var change = StoredWorkFixtures.work(jdbc, project, true, 1, "Change", null, author, AT);
        connectActivitySource(workspace, provider);
        change.select(
                workspace.getId(), WorkFixtures.active(workspace.getId(), new ItemKind(ItemKind.GITLAB_MERGE_REQUEST)));
    }

    /**
     * The file, or nothing when the export is refused for now. A refusal fails the export. It stays open for a later
     * delivery when nobody answered.
     */
    private String currentExport() {
        long exportId = seedExport(teammate);
        try {
            worker.generate(exportId, teammate);
        } catch (RuntimeException unanswered) {
            assertThat(TransientFailures.isTransient(unanswered)).isTrue();
        }
        var export = read(exportId, teammate);
        if (export.getStatus() == AccountExport.Status.READY) return payload(exportId, teammate);
        assertThat(export.getPayload()).isNull();
        // An open export would refuse the next one.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(teammate);
            exports.deleteById(exportId);
        });
        return "";
    }

    /** The administrator's erasure as the service admits it, without running a step. */
    private UUID admit() {
        UUID request = personData
                .preview(administrator, null, List.of(erased))
                .request()
                .getId();
        personData.requestErasure(request, administrator, true, false);
        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.ERASING);
        return request;
    }

    private void fail(UUID request) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> Objects.requireNonNull(entities.find(StoredPersonDataRequest.class, request))
                                .fail("TEST"));
    }

    private PersonRequest request(UUID request) {
        return personData.get(request).request();
    }

    private void assertFrozen(long id) {
        assertThat(payload(id, teammate))
                .as("the Check that the erasure deletes stays out, and the teammate's own Check stays in")
                .contains(derived.toString(), RESPONSE, OWN)
                .doesNotContain(DERIVED);
    }

    private void response(UUID feedback, String comment, Instant at) {
        jdbc.update(
                "INSERT INTO feedback_response(id,workspace_id,account_id,finding_version_id,resolution,comment,created_at)"
                        + " VALUES (?,?,?,?,'ADDRESSED',?,?)",
                UUID.randomUUID(),
                workspace.getId(),
                teammate,
                feedback,
                comment,
                Timestamp.from(at));
    }

    private void awaitBlockedBy(int pid, CompletableFuture<?> waiting) {
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return waiting.isDone()
                    || Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            pid));
        });
    }

    private ExportGenerationWorker worker(ExportRunner exportsRunner) {
        return new ExportGenerationWorker(
                exports,
                accountRepository,
                exportsRunner,
                mapper,
                writer,
                new PrivacyJobMetrics(new SimpleMeterRegistry()),
                transactionManager,
                ownerScope);
    }

    private long readyExport(long accountId) {
        long exportId = seedExport(accountId);
        worker.generate(exportId, accountId);
        assertThat(read(exportId, accountId).getStatus()).isEqualTo(AccountExport.Status.READY);
        return exportId;
    }

    /** What the export holds, read in a transaction, as the worker reads it under the owner's fence. */
    private List<FeedbackExportAdapter.Received> received() {
        return owned(() -> feedbackExport.received(teammate));
    }

    private <T> T owned(Supplier<T> read) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(teammate);
            return read.get();
        }));
    }

    private long seedExport(long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.save(new AccountExport(accountId)).getId();
        }));
    }

    private AccountExport read(long exportId, long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.findById(exportId).orElseThrow();
        }));
    }

    private String payload(long exportId, long accountId) {
        return new String(Objects.requireNonNull(read(exportId, accountId).getPayload()), StandardCharsets.UTF_8);
    }

    private void assertExpired(long exportId, long accountId) {
        var export = read(exportId, accountId);
        assertThat(export.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(export.getPayload()).isNull();
    }
}
