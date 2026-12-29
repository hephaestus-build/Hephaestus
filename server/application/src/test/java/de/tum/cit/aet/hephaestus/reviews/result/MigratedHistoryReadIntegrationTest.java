package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.facts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.hibernate.SessionFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class MigratedHistoryReadIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    WebTestClient http;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    IdentityRepository identities;

    @Autowired
    JsonMapper json;

    @Autowired
    EvidenceReceipts copies;

    @Autowired
    ResultSourceAuthorization authorization;

    @Autowired
    ResultVisibilityPolicy visibility;

    @Autowired
    ResultRepository results;

    @Autowired
    AccountRepository accounts;

    @Autowired
    PersonDataService personData;

    @Autowired
    EntityManagerFactory entities;

    @Autowired
    SqlRequestTrace requests;

    @MockitoBean
    ScmItemSourceAccess source;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        when(source.kinds()).thenReturn(Set.of(new ItemKind("scm.pull_request")));
        when(source.permits(any(), any())).thenReturn(true);
        // The human recorded standing asks the source's typed check; the real adapter is proven elsewhere.
        when(source.permits(any(), any(), any())).thenReturn(true);
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Test
    void shouldHideSemanticProblemKeysWhenSourceUseIsRefused() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        String semanticKey = "private-authentication-credential";
        jdbc.update(
                "UPDATE problem SET key = ? WHERE workspace_id = ? AND result_id = ?",
                semanticKey,
                scenario.workspace().getId(),
                result.getId());
        var problemId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM problem WHERE workspace_id = ? AND result_id = ?",
                UUID.class,
                scenario.workspace().getId(),
                result.getId()));
        var paths = Map.of(
                "/practices/results/" + result.getId(), "$.problems[0].key",
                "/practices/reviews/results/" + result.getId(), "$.problems[0].key",
                "/practices/reviews/problems/" + problemId, "$.problem.key");
        for (var entry : paths.entrySet()) {
            get(entry.getKey())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath(entry.getValue())
                    .isEqualTo(semanticKey)
                    .jsonPath(entry.getValue().replace(".key", ".summary"))
                    .isEqualTo("A recorded problem");
        }
        when(source.permits(any(), any())).thenReturn(false);
        for (var entry : paths.entrySet()) {
            get(entry.getKey())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath(entry.getValue())
                    .value(value -> assertThat(value).isNull())
                    .jsonPath(entry.getValue().replace(".key", ".summary"))
                    .isEqualTo("Evidence hidden");
        }
    }

    @Test
    void shouldReadAMigratedRowInAHistoryAsItsFullRecordReadsIt() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var retained = json.createObjectNode();
        retained.set("citations", Objects.requireNonNull(result.getEvidence()).path("citations"));
        migrated(result, retained.toString());
        var full = results.findById(Objects.requireNonNull(result.getId()))
                .orElseThrow()
                .facts();

        var history = results.forDevelopersSince(
                scenario.workspace().getId(),
                List.of(Objects.requireNonNull(result.getDeveloperId())),
                Instant.EPOCH,
                false);

        assertThat(full.migratedHistory()).isTrue();
        assertThat(history)
                .filteredOn(row -> row.id().equals(result.getId()))
                .singleElement()
                .isEqualTo(full);
    }

    @Test
    void shouldReadMigratedTextAndQuotesAsUnverifiedHistoryWithoutCustodyReceipts() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        var retained = json.createObjectNode();
        retained.set("citations", Objects.requireNonNull(result.getEvidence()).path("citations"));
        migrated(result, retained.toString());
        get("/practices/reviews/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEqualTo("Recorded result")
                .jsonPath("$.currentness")
                .isEqualTo("UNVERIFIABLE")
                .jsonPath("$.unverifiableReason")
                .isEqualTo("RECORD_MISSING")
                .jsonPath("$.capturedAt")
                .isEmpty()
                .jsonPath("$.evidenceHidden")
                .isEqualTo(false)
                .jsonPath("$.evidence.citations[0].quote")
                .isEqualTo("changed();");
        get("/practices/items/" + scenario.item().getId() + "/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].review.id")
                .isEqualTo(result.getReviewId().toString())
                .jsonPath("$.content[0].results[0].currentness")
                .isEqualTo("UNVERIFIABLE")
                .jsonPath("$.content[0].results[0].unverifiableReason")
                .isEqualTo("RECORD_MISSING")
                .jsonPath("$.content[0].results[0].currentnessLabel.code")
                .isEqualTo("practice.currentness.unverifiable")
                .jsonPath("$.content[0].results[0].unverifiableReasonLabel.code")
                .isEqualTo("practice.unverifiable-reason.record-missing")
                .jsonPath("$.content[0].results[0].unverifiableReasonLabel.text")
                .isEqualTo("We cannot verify what this observation was based on.");
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("90000000" + scenario.account().getId());
        identities.saveAndFlush(identity);
        var feedbackId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at,checks) "
                        + "VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE','DELIVERED','Legacy feedback',now(),now(),'{}')",
                feedbackId,
                scenario.workspace().getId(),
                result.getReviewId(),
                scenario.item().getId(),
                scenario.item().getId(),
                scenario.workspace().getId(),
                scenario.account().getId());
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal) VALUES (?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                feedbackId,
                result.getId(),
                scenario.account().getId());
        get("/practices/feedback/practice-page")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].id")
                .isEqualTo(feedbackId.toString())
                .jsonPath("$[0].unverifiedHistory")
                .isEqualTo(true)
                .jsonPath("$[0].copy.state")
                .isEqualTo("NONE")
                .jsonPath("$[0].copy.deadline")
                .isEmpty();
        get("/practices/feedback/" + feedbackId + "/card")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.copyState")
                .isEqualTo("NONE");
        when(source.permits(any(), any())).thenReturn(false);
        get("/practices/reviews/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEmpty()
                .jsonPath("$.evidenceHidden")
                .isEqualTo(true);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"citations\":[]}",
                "{\"openQuestions\":[]}",
                "{\"citations\":null,\"openQuestions\":null}"
            })
    void shouldReadAnOlderEvidenceObjectWithoutInventingQuotations(String retained) {
        var result = data.operationalResult(scenario, ResultOutcome.MET, Instant.now());
        migrated(result, retained);
        get("/practices/reviews/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEqualTo("Recorded result")
                .jsonPath("$.evidence.citations.length()")
                .isEqualTo(0)
                .jsonPath("$.evidence.openQuestions.length()")
                .isEqualTo(0);
        when(source.permits(any(), any())).thenReturn(false);
        get("/practices/reviews/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.evidenceHidden")
                .isEqualTo(true)
                .jsonPath("$.evidence")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETE", "UNKNOWN"})
    void shouldRefuseMigratedHistoryAfterAnIdentityInAReadyCopyIsErased(String dependencies) {
        var result = data.operationalResult(scenario, ResultOutcome.MET, Instant.now());
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        var copiedPerson = data.member(scenario.workspace().getId());
        var providerId = identity(copiedPerson);
        var job = producingJob(result);
        var payload = json.createObjectNode().put("dependencies", dependencies);
        payload.putArray("repositories");
        payload.putArray("identities")
                .addObject()
                .put("providerType", "GITHUB")
                .put("providerOrigin", "https://github.com")
                .put("subject", "history-" + copiedPerson.getId());
        receipt(job, payload.toString());
        assertThat(copies.custody(scenario.workspace().getId(), List.of(job), null)
                        .complete())
                .isEqualTo(dependencies.equals("COMPLETE"));
        assertThat(authorization.permitsHistory(
                        scenario.workspace().getId(), result.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind) VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                providerId,
                "history-" + copiedPerson.getId());
        var retained = copies.custody(scenario.workspace().getId(), List.of(job), null);
        assertThat(retained.complete()).isFalse();
        assertThat(retained.refused()).isTrue();
        assertThat(retained.copiedIdentities()).hasSize(1);
        assertThat(authorization.permitsHistory(
                        scenario.workspace().getId(), result.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        assertThat(authorization.permits(
                        scenario.workspace().getId(), result.getId(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertThat(authorization.permitsHumanStanding(scenario.workspace().getId(), facts(List.of(stored(result)))))
                .isEmpty();
        get("/practices/reviews/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEmpty()
                .jsonPath("$.evidence")
                .isEmpty()
                .jsonPath("$.evidenceHidden")
                .isEqualTo(true);
    }

    /**
     * #5223: an erasure deletes a migrated result's review items before the result. Stopped between the two steps, it
     * leaves a result whose custody names no copied person, which a history read would admit. Until the erasure
     * completes, no history read admits a result that it froze for deletion; a preview freezes nothing.
     */
    @Test
    void shouldKeepMigratedHistoryClosedWhileAStoppedErasureStillHasToDeleteIt() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        long workspaceId = scenario.workspace().getId();
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        // What the erasure's review_item step leaves: no review item names whose words the result copied.
        jdbc.update("DELETE FROM review_item WHERE workspace_id=? AND result_id=?", workspaceId, result.getId());
        // Each read that the stopped erasure closes below serves the row before any request exists.
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(result))), purpose))
                .containsExactly(result.getId());
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(stored(result)))))
                .containsExactly(result.getId());
        assertThat(authorization.permitsHistory(workspaceId, result.getId(), purpose))
                .isTrue();

        UUID preview = erasureSelecting(result, "PREVIEW");
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(result))), purpose))
                .containsExactly(result.getId());
        jdbc.update("DELETE FROM person_data_request WHERE id=?", preview);

        erasureSelecting(result, "FAILED");
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(result))), purpose))
                .isEmpty();
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(stored(result)))))
                .isEmpty();
        assertThat(authorization.permitsHistory(workspaceId, result.getId(), purpose))
                .isFalse();
    }

    /**
     * #5649: a real erasure that stopped after its review-item step and before its result step keeps the result it froze
     * closed while the request is {@code FAILED}.
     */
    @Test
    void shouldRefuseMigratedHistoryWhileARealErasureStoppedBeforeItsResultStep() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        long workspaceId = scenario.workspace().getId();
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        assertThat(authorization.permitsHistory(workspaceId, result.getId(), purpose))
                .isTrue();
        var admin = new Account("History erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        UUID request = personData
                .preview(adminId, scenario.account().getId(), List.of())
                .request()
                .getId();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION test_stop_before_result_step() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'The erasure stops before its result step'; END $$;
                CREATE TRIGGER test_stop_before_result_step BEFORE DELETE ON result
                   FOR EACH ROW WHEN (OLD.id='%s'::uuid) EXECUTE FUNCTION test_stop_before_result_step();
                """.formatted(result.getId()));
        try {
            personData.requestErasure(request, adminId, true, false);
            personData.run(request);
        } finally {
            owner.execute("DROP TRIGGER test_stop_before_result_step ON result;"
                    + " DROP FUNCTION test_stop_before_result_step();");
        }

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_item WHERE workspace_id=? AND result_id=?",
                        Long.class,
                        workspaceId,
                        result.getId()))
                .as("the review-item step committed")
                .isZero();
        assertThat(results.findByIdAndWorkspaceId(result.getId(), workspaceId)).isPresent();
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(result))), purpose))
                .isEmpty();
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(stored(result)))))
                .isEmpty();
        assertThat(authorization.permitsHistory(workspaceId, result.getId(), purpose))
                .isFalse();
    }

    /** #5223: an erasure that completed after the rows were read deleted the result; its words are not served. */
    @Test
    void shouldNotServeMigratedHistoryThatAnErasureDeletedAfterItsRowsWereRead() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        long workspaceId = scenario.workspace().getId();
        jdbc.update("DELETE FROM review_item WHERE workspace_id=? AND result_id=?", workspaceId, result.getId());
        var read = facts(List.of(stored(result)));

        historical("DELETE FROM result WHERE workspace_id=? AND id=?", workspaceId, result.getId());

        assertThat(authorization.permitsAllHistory(workspaceId, read, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    /** A person-data request in {@code state} whose frozen selection names the result for deletion. */
    private UUID erasureSelecting(Result result, String state) {
        UUID request = UUID.randomUUID();
        var selections = json.createObjectNode();
        selections
                .putObject("result")
                .putArray("rows")
                .addObject()
                .putObject("columns")
                .put("id", result.getId().toString())
                .put("workspace_id", Long.toString(scenario.workspace().getId()));
        jdbc.update(
                "INSERT INTO person_data_request(id,state,created_at,expires_at,version,selections_json,counts_json,"
                        + "completed_json) VALUES (?,?,now(),now() + interval '1 day',0,?,'{}','{}')",
                request,
                state,
                selections.toString());
        return request;
    }

    @Test
    void shouldPermitAnUnlinkedCopiedContributorUntilADisabledLinkNamesAnInactiveAccount() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        var job = producingJob(result);
        var subject = "unlinked-" + UUID.randomUUID();
        var payload = json.createObjectNode().put("dependencies", "COMPLETE");
        payload.putArray("repositories");
        payload.putArray("identities")
                .addObject()
                .put("providerType", "GITHUB")
                .put("providerOrigin", "https://github.com")
                .put("subject", subject);
        receipt(job, payload.toString());
        var providerId = provider();
        assertThat(authorization.permitsHistory(
                        scenario.workspace().getId(), result.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();

        var closed = data.member(scenario.workspace().getId());
        jdbc.update("UPDATE account SET status='DELETING' WHERE id=?", closed.getId());
        var link = new Identity();
        link.setAccount(closed);
        link.setProviderId(providerId);
        link.setProviderUserKey(subject);
        link.setDisabledAt(Instant.now());
        identities.saveAndFlush(link);
        assertThat(authorization.permitsHistory(
                        scenario.workspace().getId(), result.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    @Test
    void shouldReadACurrentResultForAiAfterAPersonItQuotesChoosesNoAiOrIsBlockedUntilThatPersonIsErased() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        var job = producingJob(result);
        long workspaceId = scenario.workspace().getId();
        var quoted = data.member(workspaceId);
        identity(quoted);
        var payload = json.createObjectNode().put("dependencies", "COMPLETE");
        payload.putArray("repositories");
        payload.putArray("identities")
                .addObject()
                .put("providerType", "GITHUB")
                .put("providerOrigin", "https://github.com")
                .put("subject", "history-" + quoted.getId());
        receipt(job, payload.toString());
        var purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        assertThat(authorization.permits(workspaceId, result.getId(), purpose)).isTrue();

        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", quoted.getId());
        assertThat(authorization.permits(workspaceId, result.getId(), purpose)).isTrue();
        jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", quoted.getId());
        assertThat(authorization.permits(workspaceId, result.getId(), purpose)).isTrue();
        jdbc.update("UPDATE account SET status='DELETING' WHERE id=?", quoted.getId());
        assertThat(authorization.permits(workspaceId, result.getId(), purpose)).isFalse();
    }

    @Test
    void shouldCountAMigratedStandingOfANoAiDeveloperWhileEveryProcessingReadStillRefusesIt() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now().minusSeconds(60));
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        long workspaceId = scenario.workspace().getId();
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?",
                scenario.account().getId());
        var row = stored(result);

        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(row))))
                .containsExactly(row.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(row)), Instant.now()))
                .containsExactly(row.getId());
        // History, delivery, review and conversation keep the AI choice.
        for (var purpose : SourceUsePurpose.values()) {
            assertThat(authorization.permitsHistory(workspaceId, row.getId(), purpose))
                    .isFalse();
            assertThat(authorization.permits(workspaceId, row.getId(), purpose)).isFalse();
        }
        assertThat(visibility.permitsAt(
                        workspaceId, facts(List.of(row)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, Instant.now()))
                .isEmpty();
        assertThat(authorization.permitsHumanStanding(workspaceId + 1, facts(List.of(row))))
                .isEmpty();

        when(source.permits(any(), any(), any())).thenReturn(false);
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(row))))
                .isEmpty();
        when(source.permits(any(), any(), any())).thenReturn(true);
        jdbc.update(
                "UPDATE account SET status='DELETING' WHERE id=?",
                scenario.account().getId());
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(row))))
                .isEmpty();
    }

    @Test
    void shouldClassifyMigratedEvidenceBeforeEndedResultsAndMissingProof() {
        var at = Instant.now().minusSeconds(60);
        var legacy = data.result(scenario, ResultOutcome.NOT_MET, at);
        long ws = legacy.getWorkspaceId();
        historical(
                "UPDATE result SET evidence_version=0,practice_version_id=NULL,ended_at=recorded_at,end_reason='REPLACED' WHERE workspace_id=? AND id=?",
                ws,
                legacy.getId());
        var ended = data.result(scenario, ResultOutcome.NOT_MET, at.plusSeconds(1));
        historical(
                "UPDATE result SET coverage=NULL,ended_at=recorded_at,end_reason='REPLACED' WHERE workspace_id=? AND id=?",
                ws,
                ended.getId());
        var missing = data.result(scenario, ResultOutcome.NOT_MET, at.plusSeconds(2));
        historical("UPDATE result SET coverage=NULL WHERE workspace_id=? AND id=?", ws, missing.getId());
        for (var state : Currentness.values()) {
            var filter = new ResultQueryFilter(
                    null,
                    legacy.getItemId(),
                    null,
                    scenario.practice().getSlug(),
                    null,
                    null,
                    null,
                    null,
                    state,
                    null,
                    null,
                    null,
                    null);
            List<UUID> expected = switch (state) {
                case CURRENT -> List.of();
                case STALE -> List.of(ended.getId());
                case UNVERIFIABLE -> List.of(missing.getId(), legacy.getId());
            };
            assertThat(results.list(ws, filter, ResultSort.NEWEST, false, PageRequest.ofSize(3))
                            .getContent())
                    .extracting(Result::getId)
                    .containsExactlyElementsOf(expected);
            assertThat(results.countMatching(ws, filter, false)).isEqualTo(expected.size());
        }
    }

    @Test
    void shouldSkipUnpinnedMigratedResultsBeforePagingHistory(@Autowired ResultHistoryRepository history) {
        var pinned = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(60));
        // A practice holds one open result per item and person (uk_result_current): the newer result replaced it.
        historical(
                "UPDATE result SET ended_at=recorded_at,end_reason='REPLACED' WHERE workspace_id=? AND id=?",
                pinned.getWorkspaceId(),
                pinned.getId());
        var legacy = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        long workspace = legacy.getWorkspaceId();
        migrated(legacy, Objects.requireNonNull(legacy.getEvidence()).toString());
        historical(
                "UPDATE result SET practice_version_id=NULL WHERE workspace_id=? AND id=?", workspace, legacy.getId());

        var page = PageRequest.ofSize(1);
        long account = Objects.requireNonNull(scenario.account().getId());
        assertThat(history.forDeveloper(workspace, account, Instant.EPOCH, page))
                .extracting(Result::getId)
                .containsExactly(pinned.getId());
        assertThat(history.forItem(workspace, legacy.getItemId(), legacy.getPracticeId(), page))
                .extracting(Result::getId)
                .containsExactly(pinned.getId());
    }

    @Test
    void shouldCountAnUnpinnedMigratedStandingButRefuseAVersionOfAnotherWorkspace() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(60));
        migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        long workspaceId = scenario.workspace().getId();
        historical(
                "UPDATE result SET practice_version_id=NULL WHERE workspace_id=? AND id=?",
                workspaceId,
                result.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(result))), Instant.now()))
                .containsExactly(result.getId());

        var foreign = Objects.requireNonNull(
                data.scenario().practice().getCurrentVersion().getId());
        historical(
                "UPDATE result SET practice_version_id=? WHERE workspace_id=? AND id=?",
                foreign,
                workspaceId,
                result.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(result))), Instant.now()))
                .isEmpty();

        historical(
                "UPDATE result SET practice_version_id=? WHERE workspace_id=? AND id=?",
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId()),
                workspaceId,
                result.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(result))), Instant.now()))
                .containsExactly(result.getId());
        jdbc.update(
                "INSERT INTO result_mark(id,workspace_id,result_id,kind,reason,created_at)"
                        + " VALUES (?,?,?,'INCORRECT','Wrong verdict',now() - interval '1 minute')",
                UUID.randomUUID(),
                workspaceId,
                result.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(result))), Instant.now()))
                .isEmpty();
    }

    @Test
    void shouldAuthorizeManyResultsOfOneWorkInBoundedQueriesWithTheAnswersOfSingleReads() {
        long workspaceId = scenario.workspace().getId();
        var rows = chain(6);
        var expected = singleReads(workspaceId, rows);
        // The migrated rows count as earlier reviews; the newest keeps current proof without a capture receipt.
        assertThat(expected).hasSize(5);

        var all = statements(() -> authorization.permitsHumanStanding(workspaceId, facts(rows)));
        var two = statements(
                () -> authorization.permitsHumanStanding(workspaceId, facts(List.of(rows.getFirst(), rows.getLast()))));
        assertThat(all.permitted()).isEqualTo(expected);
        // Read row by row, the four extra results would add two assignment queries each.
        assertThat(all.statements()).isEqualTo(two.statements());

        var foreign = statements(() -> authorization.permitsHumanStanding(workspaceId + 1, facts(rows)));
        assertThat(foreign.permitted()).isEmpty();
        assertThat(foreign.statements()).isZero();

        when(source.permits(any(), any(), any())).thenReturn(false);
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(rows))).isEmpty();
        assertThat(singleReads(workspaceId, rows)).isEmpty();
    }

    @Test
    void shouldAdmitInOneBatchExactlyTheResultsThatSingleReadsAdmitForEveryPurpose() {
        long workspaceId = scenario.workspace().getId();
        var rows = chain(4);
        // The newest keeps current proof; complete custody lets processing purposes admit it too.
        historical(
                "UPDATE review_item SET detail=CAST(? AS jsonb) WHERE workspace_id=? AND result_id=?",
                retainedCustody(true),
                workspaceId,
                rows.getLast().getId());
        var stored = rows.stream().map(this::stored).toList();
        var batch = new ArrayList<>(stored);
        batch.add(data.result(data.scenario(), ResultOutcome.MET, Instant.now()));

        boolean anyAdmitted = false;
        for (var purpose : SourceUsePurpose.values()) {
            var current = stored.stream()
                    .filter(row -> authorization.permits(workspaceId, row.getId(), purpose))
                    .map(Result::getId)
                    .collect(Collectors.toSet());
            var history = stored.stream()
                    .filter(row -> authorization.permitsHistory(workspaceId, row.getId(), purpose))
                    .map(Result::getId)
                    .collect(Collectors.toSet());
            assertThat(authorization.permitsAll(workspaceId, facts(batch), purpose))
                    .isEqualTo(current);
            assertThat(authorization.permitsAllHistory(workspaceId, facts(batch), purpose))
                    .isEqualTo(history);
            anyAdmitted |= !current.isEmpty() && !history.isEmpty();
        }
        assertThat(anyAdmitted).isTrue();
    }

    @Test
    void shouldShareLookupsOnlyInsideOneReadOfTheWorkspaceAndAnswerFreshlyAfterIt() {
        long workspaceId = scenario.workspace().getId();
        var rows = chain(3);
        var first = authorization.asOneRead(workspaceId, () -> {
            var permitted = authorization.permitsHumanStanding(workspaceId, facts(rows));
            // A read of another workspace inside it neither joins nor ends it.
            assertThat(authorization.asOneRead(
                            workspaceId + 1, () -> authorization.permitsHumanStanding(workspaceId + 1, facts(rows))))
                    .isEmpty();
            var again = statements(() -> authorization.permitsHumanStanding(workspaceId, facts(rows)));
            assertThat(again.permitted()).isEqualTo(permitted);
            assertThat(again.statements()).isZero();
            return permitted;
        });
        assertThat(first).isNotEmpty();

        assertThatThrownBy(() -> authorization.asOneRead(workspaceId, () -> {
                    authorization.permitsHumanStanding(workspaceId, facts(rows));
                    throw new IllegalStateException("The read failed.");
                }))
                .isInstanceOf(IllegalStateException.class);
        when(source.permits(any(), any(), any())).thenReturn(false);
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(rows))).isEmpty();
    }

    @Test
    void shouldRefuseOnlyTheResultWhoseRetainedCustodyConflictsWhenReadTogether() {
        long workspaceId = scenario.workspace().getId();
        var rows = chain(2);
        var older = rows.getFirst();
        var newer = rows.getLast();
        migrated(newer, Objects.requireNonNull(newer.getEvidence()).toString());
        historical(
                "UPDATE review_item SET detail=CAST(? AS jsonb) WHERE workspace_id=? AND result_id=?",
                retainedCustody(true),
                workspaceId,
                older.getId());
        var both = List.of(stored(older), stored(newer));
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(both)))
                .containsExactlyInAnyOrder(older.getId(), newer.getId());

        // Another review's assignment reuses the older result with a different receipt, and stops producing the newer.
        historical(
                "UPDATE review_item SET result_id=?,detail=CAST(? AS jsonb) WHERE workspace_id=? AND result_id=?",
                older.getId(),
                retainedCustody(false),
                workspaceId,
                newer.getId());
        var conflicted = List.of(stored(older), stored(newer));
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(conflicted)))
                .containsExactly(newer.getId());
        assertThat(singleReads(workspaceId, conflicted)).containsExactly(newer.getId());
    }

    @Test
    void shouldKeepPermittedFeedbackRequestCostBoundedWithRealEvidenceAuthorization() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        receipt(producingJob(result), "{\"dependencies\":\"COMPLETE\",\"identities\":[],\"repositories\":[]}");
        identity(scenario.account());
        assertThat(visibility.permitsHistory(
                        scenario.workspace().getId(),
                        facts(List.of(stored(result))),
                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .containsExactly(result.getId());
        // Several feedback entries can quote the same result; authorization must read that support once.
        for (int index = 0; index < 2; index++) visibleFeedback(result);
        var small = measuredFeedbackPage(2);
        for (int index = 2; index < 8; index++) visibleFeedback(result);

        var larger = measuredFeedbackPage(8);

        assertThat(larger.statements())
                .as("small=%s, larger=%s", small.statements(), larger.statements())
                .isEqualTo(small.statements());
    }

    private SqlStatementCounter.Measurement<WebTestClient.BodyContentSpec> measuredFeedbackPage(int count) {
        return requests.measure(
                http,
                client -> client.get()
                        .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug()
                                + "/practices/reviews/feedback?size=32")
                        .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(count)
                        .jsonPath("$.content[*].bodyPreview")
                        .value(value -> assertThat(value).isEqualTo(Collections.nCopies(count, "Visible feedback.")))
                        .jsonPath("$.content[?(@.textHidden==true)]")
                        .isEmpty());
    }

    private void visibleFeedback(Result result) {
        var id = UUID.randomUUID();
        jdbc.update(
                """
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED','Visible feedback.',now(),now())
            """,
                id,
                scenario.workspace().getId(),
                result.getReviewId(),
                result.getItemId(),
                result.getItemId(),
                scenario.workspace().getId(),
                result.getDeveloperId());
        jdbc.update("""
            INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES(?,?,?,?,?,0)
            """, UUID.randomUUID(), scenario.workspace().getId(), id, result.getId(), result.getDeveloperId());
    }

    @ParameterizedTest
    @CsvSource({"PRACTICE_PAGE,0", "CONVERSATION,0", "ON_WORK,0", "PRACTICE_PAGE,1", "CONVERSATION,1", "ON_WORK,1"})
    void shouldShowEachFeedbackToAnAdminExceptThatOfAConversation(
            FeedbackDestination destination, int evidenceVersion) {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        if (evidenceVersion == 0)
            migrated(result, Objects.requireNonNull(result.getEvidence()).toString());
        var job = producingJob(result);
        receipt(job, "{\"dependencies\":\"COMPLETE\",\"identities\":[],\"repositories\":[]}");
        identity(scenario.account());
        var feedbackId = UUID.randomUUID();
        String body = "Private feedback sentinel";
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at,checks) "
                        + "VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,?,'DELIVERED',?,now(),now(),'{}')",
                feedbackId,
                scenario.workspace().getId(),
                result.getReviewId(),
                scenario.item().getId(),
                scenario.item().getId(),
                scenario.workspace().getId(),
                scenario.account().getId(),
                destination.name(),
                body);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal) VALUES (?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                feedbackId,
                result.getId(),
                scenario.account().getId());
        var conversation = UUID.randomUUID();
        var message = UUID.randomUUID();
        if (destination == FeedbackDestination.CONVERSATION) {
            jdbc.update(
                    "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at) VALUES (?,?,?,now(),now())",
                    conversation,
                    scenario.workspace().getId(),
                    scenario.account().getId());
            jdbc.update(
                    "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,created_at) VALUES (?,?,?,?,1,'ANSWER','APP',?,now())",
                    message,
                    scenario.workspace().getId(),
                    conversation,
                    scenario.account().getId(),
                    body);
        }
        if (destination == FeedbackDestination.CONVERSATION) {
            jdbc.update(
                    "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_posted_at,conversation_entry_id) VALUES (gen_random_uuid(),?,?,'CHAT_TURN',0,'POSTED',now(),?)",
                    scenario.workspace().getId(),
                    feedbackId,
                    message);
        } else {
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            """
              WITH stored AS (
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,path)
                VALUES (gen_random_uuid(),?,?,?,0,?,?) RETURNING id,workspace_id,feedback_id
              )
              INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,posted_at)
              SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT','POSTED',now() FROM stored
              """,
                            scenario.workspace().getId(),
                            feedbackId,
                            destination == FeedbackDestination.ON_WORK ? "FILE_NOTE" : "SUMMARY",
                            destination == FeedbackDestination.ON_WORK ? body : null,
                            destination == FeedbackDestination.ON_WORK ? "src/Main.java" : null);
        }
        var operator = admin();
        var list = get(operator, "/practices/reviews/feedback?reviewId=" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody();
        if (destination == FeedbackDestination.CONVERSATION) {
            list.jsonPath("$.totalElements").isEqualTo(0).jsonPath("$.content").isEmpty();
            get(operator, "/practices/reviews/feedback/" + feedbackId)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            get("/conversation/entries")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].id")
                    .isEqualTo(message.toString())
                    .jsonPath("$.content[0].text")
                    .isEqualTo(body);
            get(operator, "/conversation/entries/" + message + "/thread")
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            return;
        }
        list.jsonPath("$.content[0].id")
                .isEqualTo(feedbackId.toString())
                .jsonPath("$.content[0].textHidden")
                .isEqualTo(false)
                .jsonPath("$.content[0].bodyPreview")
                .isEqualTo(body);
        get(operator, "/practices/reviews/feedback/" + feedbackId)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.textHidden")
                .isEqualTo(false)
                .jsonPath("$.body")
                .isEqualTo(body)
                .jsonPath("$.copies[0].body")
                // The one copy of feedback on a practice page is its summary, whose words are the body.
                .isEqualTo(destination == FeedbackDestination.ON_WORK ? body : null);
        if (destination == FeedbackDestination.PRACTICE_PAGE) {
            get("/practices/feedback/practice-page")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$[0].id")
                    .isEqualTo(feedbackId.toString())
                    .jsonPath("$[0].body")
                    .isEqualTo(body);
            get(operator, "/practices/feedback/practice-page")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$")
                    .isEmpty();
        }
    }

    /** Two tabs show the closed answer. One clears it, and the other then saves what it still shows. */
    @Test
    void shouldNotShowAdminsAClosedAnswerThatAnOldTabSavesAgain() {
        var feedback = readableFeedback();
        var closed = closedAnswer(feedback);
        var admin = admin();
        clear(feedback);

        refusesAsChanged(answer(feedback, "Only for me.", false, closed));
        refusesAsChanged(answer(feedback, "Only for me.", true, closed));
        adminReads(admin, feedback, null);
        // A page from before the mark names no answer and says nothing about admins.
        answer(feedback, "Only for me.", null, null).expectStatus().isOk().expectBody(Void.class);
        adminReads(admin, feedback, null);

        clear(feedback);
        answer(feedback, "For everyone.", true, null).expectStatus().isOk().expectBody(Void.class);
        adminReads(admin, feedback, "For everyone.");
    }

    /** One tab clears the closed answer and gives a new one before the other saves. */
    @Test
    void shouldKeepTheNewAnswerWhenAnOldTabSavesTheOneBefore() {
        var feedback = readableFeedback();
        var closed = closedAnswer(feedback);
        var admin = admin();
        clear(feedback);
        var open = Objects.requireNonNull(answer(feedback, "For everyone.", true, null)
                        .expectStatus()
                        .isOk()
                        .expectBody(FeedbackResponseDTO.class)
                        .returnResult()
                        .getResponseBody())
                .id();

        refusesAsChanged(answer(feedback, "Only for me.", false, closed));
        refusesAsChanged(answer(feedback, "Only for me.", true, null));
        adminReads(admin, feedback, "For everyone.");

        answer(feedback, "For everyone, again.", true, open)
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        adminReads(admin, feedback, "For everyone, again.");
    }

    @Test
    void shouldShowAnAnswerToAnAdminOnlyWhileTheWorkIsReadable() {
        var feedback = readableFeedback();
        var admin = admin();
        answer(feedback, "For everyone.", true, null).expectStatus().isOk().expectBody(Void.class);
        adminReads(admin, feedback, "For everyone.");

        when(source.permits(any(), any())).thenReturn(false);
        adminReads(admin, feedback, null);
    }

    /** Delivered feedback on a practice page, whose work an admin may read. */
    private UUID readableFeedback() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        receipt(producingJob(result), "{\"dependencies\":\"COMPLETE\",\"identities\":[],\"repositories\":[]}");
        identity(scenario.account());
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at,checks) "
                        + "SELECT ?,workspace_id,?,id,kind,?,'PRACTICE_PAGE','DELIVERED','Feedback',now(),now(),'{}' FROM item WHERE id=?",
                id,
                result.getReviewId(),
                scenario.account().getId(),
                scenario.item().getId());
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal) VALUES (?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                id,
                result.getId(),
                scenario.account().getId());
        return id;
    }

    /** An answer that the last release stored. */
    private UUID closedAnswer(UUID feedback) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback_response(id,workspace_id,feedback_id,usefulness,comment,created_at) VALUES (?,?,?,'UNHELPFUL','Only for me.',now())",
                id,
                scenario.workspace().getId(),
                feedback);
        return id;
    }

    private Scenario admin() {
        var account = data.member(scenario.workspace().getId());
        jdbc.update(
                "UPDATE membership SET role='ADMIN' WHERE workspace_id=? AND account_id=?",
                scenario.workspace().getId(),
                account.getId());
        return new Scenario(scenario.workspace(), account, scenario.practice(), scenario.item());
    }

    private String answerTo(UUID feedback) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/feedback/" + feedback
                + "/response";
    }

    private void clear(UUID feedback) {
        http.delete()
                .uri(answerTo(feedback))
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec answer(
            UUID feedback, String comment, @Nullable Boolean adminsMayRead, @Nullable UUID replacesId) {
        return http.put()
                .uri(answerTo(feedback))
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .bodyValue(new FeedbackResponseRequestDTO(
                        FeedbackUsefulness.HELPFUL, null, comment, null, adminsMayRead, replacesId))
                .exchange();
    }

    private static void refusesAsChanged(WebTestClient.ResponseSpec response) {
        response.expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CHANGED_SINCE_SHOWN.uri().toString());
    }

    private void adminReads(Scenario admin, UUID feedback, @Nullable String comment) {
        var detail = get(admin, "/practices/reviews/feedback/" + feedback)
                .expectStatus()
                .isOk()
                .expectBody();
        if (comment == null) detail.jsonPath("$.response").isEmpty();
        else detail.jsonPath("$.response.comment").isEqualTo(comment);
    }

    private WebTestClient.ResponseSpec get(Scenario viewer, String path) {
        return http.get()
                .uri("/workspaces/" + viewer.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(viewer)))
                .exchange();
    }

    private long identity(Account account) {
        var providerId = provider();
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey("history-" + account.getId());
        identities.saveAndFlush(identity);
        return providerId;
    }

    private long provider() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        return Objects.requireNonNull(provider.getId());
    }

    private UUID producingJob(Result result) {
        var job = data.job(result);
        jdbc.update(
                "UPDATE review_item SET job_id=? WHERE workspace_id=? AND result_id=?",
                job,
                scenario.workspace().getId(),
                result.getId());
        return job;
    }

    private void receipt(UUID job, String payload) {
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',CAST(? AS jsonb))",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                job,
                payload);
    }

    /**
     * {@code size} results of one practice on one work, each ended by the store before the next is recorded, so one
     * holds the claim. All but the newest are then carried over as earlier reviews.
     */
    private List<Result> chain(int size) {
        var start = Instant.now().minusSeconds(3600);
        List<Result> chain = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            var at = start.plusSeconds(60L * index);
            if (!chain.isEmpty()) data.end(chain.getLast(), at);
            chain.add(data.result(scenario, index % 2 == 0 ? ResultOutcome.NOT_MET : ResultOutcome.MET, at));
        }
        chain.subList(0, size - 1)
                .forEach(row ->
                        migrated(row, Objects.requireNonNull(row.getEvidence()).toString()));
        return chain.stream().map(this::stored).toList();
    }

    /** What reading each row on its own permits: the answer a read of many must match. */
    private Set<UUID> singleReads(long workspaceId, List<Result> rows) {
        return rows.stream()
                .filter(row -> authorization
                        .permitsHumanStanding(workspaceId, facts(List.of(row)))
                        .contains(row.getId()))
                .map(Result::getId)
                .collect(Collectors.toSet());
    }

    private String retainedCustody(boolean complete) {
        var detail = json.createObjectNode();
        detail.set("custody", json.valueToTree(new HistoryCustody(complete, false, List.of(), List.of(), List.of())));
        return detail.toString();
    }

    private record Counted(Set<UUID> permitted, long statements) {}

    /**
     * The statements Hibernate prepares during one read, with statistics on only for it. Statements through a
     * `JdbcTemplate`, such as the suppression checks, are not counted.
     */
    private Counted statements(Supplier<Set<UUID>> read) {
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            var permitted = read.get();
            return new Counted(permitted, statistics.getPrepareStatementCount());
        } finally {
            statistics.setStatisticsEnabled(enabled);
            statistics.clear();
        }
    }

    private Result stored(Result result) {
        return results.findByIdAndWorkspaceId(
                        result.getId(), scenario.workspace().getId())
                .orElseThrow();
    }

    private void historical(String update, Object... arguments) {
        // Only migration writes these historical rows; ordinary writes keep their guards.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(update, arguments);
        });
    }

    private void migrated(Result result, String evidence) {
        // Only migration creates these historical rows; the new-write guard must keep refusing them.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE result SET evidence_version=0,evidence=CAST(? AS jsonb) WHERE workspace_id=? AND id=?",
                    evidence,
                    scenario.workspace().getId(),
                    result.getId());
        });
    }
}
