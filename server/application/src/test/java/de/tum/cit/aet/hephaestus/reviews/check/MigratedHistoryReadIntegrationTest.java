package de.tum.cit.aet.hephaestus.reviews.check;

import static de.tum.cit.aet.hephaestus.reviews.check.CheckTestFixtures.facts;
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
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckSort;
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
import java.util.Arrays;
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
    CheckSourceAuthorization authorization;

    @Autowired
    CheckVisibilityPolicy visibility;

    @Autowired
    CheckRepository checks;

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
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        migrated(check);
        String semanticKey = "private-authentication-credential";
        var problemId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT problem_id FROM finding WHERE workspace_id = ? AND check_id = ?",
                UUID.class,
                scenario.workspace().getId(),
                check.getId()));
        historical(
                "UPDATE problem SET key = ? WHERE workspace_id = ? AND id = ?",
                CheckProofMapper.CHOSEN_KEY + semanticKey,
                scenario.workspace().getId(),
                problemId);
        var paths = Map.of(
                "/practices/checks/" + check.getId(), "$.problems[0].key",
                "/practices/reviews/checks/" + check.getId(), "$.problems[0].key",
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
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        migrated(check);
        var full = checks.findById(Objects.requireNonNull(check.getId()))
                .orElseThrow()
                .facts();

        var history = checks.forDevelopersSince(
                scenario.workspace().getId(),
                List.of(Objects.requireNonNull(check.getAboutAccountId())),
                Instant.EPOCH,
                false);

        assertThat(full.migratedHistory()).isTrue();
        assertThat(history)
                .filteredOn(row -> row.id().equals(check.getId()))
                .singleElement()
                .isEqualTo(full);
    }

    @Test
    void shouldReadMigratedTextAsUnverifiedHistoryWithoutCustodyReceipts() {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        migrated(check);
        get("/practices/reviews/checks/" + check.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEqualTo("Recorded check")
                .jsonPath("$.currentness")
                .isEqualTo("UNVERIFIABLE")
                .jsonPath("$.unverifiableReason")
                .isEqualTo("RECORD_MISSING")
                .jsonPath("$.capturedAt")
                .isEmpty()
                .jsonPath("$.evidenceHidden")
                .isEqualTo(false)
                // No connected tool has this work, so nobody can open it there and the quote keeps only its place.
                .jsonPath("$.evidence.citations[0].hidden")
                .isNotEmpty()
                .jsonPath("$.evidence.citations[0].quote")
                .isEmpty();
        get("/practices/items/" + scenario.item().getId() + "/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].review.id")
                .isEqualTo(check.getReviewId().toString())
                .jsonPath("$.content[0].checks[0].currentness")
                .isEqualTo("UNVERIFIABLE")
                .jsonPath("$.content[0].checks[0].unverifiableReason")
                .isEqualTo("RECORD_MISSING")
                .jsonPath("$.content[0].checks[0].currentnessLabel.code")
                .isEqualTo("practice.currentness.unverifiable")
                .jsonPath("$.content[0].checks[0].unverifiableReasonLabel.code")
                .isEqualTo("practice.unverifiable-reason.record-missing")
                .jsonPath("$.content[0].checks[0].unverifiableReasonLabel.text")
                .isEqualTo("We cannot verify what this check was based on.");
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
                check.getReviewId(),
                scenario.item().getId(),
                scenario.item().getId(),
                scenario.workspace().getId(),
                scenario.account().getId());
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal) VALUES (?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                feedbackId,
                check.getId(),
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
        get("/practices/reviews/checks/" + check.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEmpty()
                .jsonPath("$.evidenceHidden")
                .isEqualTo(true);
    }

    @Test
    void shouldReadAMigratedResultThatKeptNoQuoteWithoutInventingQuotations() {
        var check = data.operationalCheck(scenario, CheckOutcome.MET, Instant.now());
        migrated(check);
        historical(
                "DELETE FROM evidence WHERE workspace_id=? AND check_id=?",
                scenario.workspace().getId(),
                check.getId());
        get("/practices/reviews/checks/" + check.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEqualTo("Recorded check")
                .jsonPath("$.evidence.citations.length()")
                .isEqualTo(0)
                .jsonPath("$.evidence.openQuestions.length()")
                .isEqualTo(0);
        when(source.permits(any(), any())).thenReturn(false);
        get("/practices/reviews/checks/" + check.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.evidenceHidden")
                .isEqualTo(true)
                .jsonPath("$.evidence")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseMigratedHistoryAfterAPersonWhoseWordsItCopiedIsErased(boolean complete) {
        var check = data.operationalCheck(scenario, CheckOutcome.MET, Instant.now());
        migrated(check);
        var copiedPerson = data.member(scenario.workspace().getId());
        var providerId = identity(copiedPerson);
        copied(check, complete, "history-" + copiedPerson.getId());
        assertThat(authorization.custody(stored(check).facts()).complete()).isEqualTo(complete);
        assertThat(authorization.permitsHistory(
                        scenario.workspace().getId(), check.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind) VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                providerId,
                "history-" + copiedPerson.getId());
        assertThat(authorization.permitsHistory(
                        scenario.workspace().getId(), check.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        assertThat(authorization.permits(
                        scenario.workspace().getId(), check.getId(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertThat(authorization.permitsHumanStanding(scenario.workspace().getId(), facts(List.of(stored(check)))))
                .isEmpty();
        get("/practices/reviews/checks/" + check.getId())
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
     * #5223: an erasure deletes a migrated check's review items before the check. Stopped between the two steps, it
     * leaves a check whose custody names no copied person, which a history read would admit. Until the erasure
     * completes, no history read admits a check that it froze for deletion; a preview freezes nothing.
     */
    @Test
    void shouldKeepMigratedHistoryClosedWhileAStoppedErasureStillHasToDeleteIt() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        migrated(check);
        long workspaceId = scenario.workspace().getId();
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        // What the erasure's review_item step leaves: no review item names whose words the check copied.
        jdbc.update(
                "DELETE FROM review_item WHERE workspace_id=? AND (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM review_check WHERE id=?)",
                workspaceId,
                check.getId());
        // Each read that the stopped erasure closes below serves the row before any request exists.
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(check))), purpose))
                .containsExactly(check.getId());
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(stored(check)))))
                .containsExactly(check.getId());
        assertThat(authorization.permitsHistory(workspaceId, check.getId(), purpose))
                .isTrue();

        UUID preview = erasureSelecting(check, "PREVIEW");
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(check))), purpose))
                .containsExactly(check.getId());
        jdbc.update("DELETE FROM person_data_request WHERE id=?", preview);

        erasureSelecting(check, "FAILED");
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(check))), purpose))
                .isEmpty();
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(stored(check)))))
                .isEmpty();
        assertThat(authorization.permitsHistory(workspaceId, check.getId(), purpose))
                .isFalse();
    }

    /**
     * #5649: a real erasure that stopped after its review-item step and before its check step keeps the check it froze
     * closed while the request is {@code FAILED}.
     */
    @Test
    void shouldRefuseMigratedHistoryWhileARealErasureStoppedBeforeItsCheckStep() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        migrated(check);
        long workspaceId = scenario.workspace().getId();
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        assertThat(authorization.permitsHistory(workspaceId, check.getId(), purpose))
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
                BEGIN RAISE EXCEPTION 'The erasure stops before its check step'; END $$;
                CREATE TRIGGER test_stop_before_result_step BEFORE DELETE ON review_check
                   FOR EACH ROW WHEN (OLD.id='%s'::uuid) EXECUTE FUNCTION test_stop_before_result_step();
                """.formatted(check.getId()));
        try {
            personData.requestErasure(request, adminId, true, false);
            personData.run(request);
        } finally {
            owner.execute("DROP TRIGGER test_stop_before_result_step ON review_check;"
                    + " DROP FUNCTION test_stop_before_result_step();");
        }

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_item WHERE workspace_id=? AND (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM review_check WHERE id=?)",
                        Long.class,
                        workspaceId,
                        check.getId()))
                .as("the review-item step committed")
                .isZero();
        assertThat(checks.findByIdAndWorkspaceId(check.getId(), workspaceId)).isPresent();
        assertThat(authorization.permitsAllHistory(workspaceId, facts(List.of(stored(check))), purpose))
                .isEmpty();
        assertThat(authorization.permitsHumanStanding(workspaceId, facts(List.of(stored(check)))))
                .isEmpty();
        assertThat(authorization.permitsHistory(workspaceId, check.getId(), purpose))
                .isFalse();
    }

    /** #5223: an erasure that completed after the rows were read deleted the check; its words are not served. */
    @Test
    void shouldNotServeMigratedHistoryThatAnErasureDeletedAfterItsRowsWereRead() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        migrated(check);
        long workspaceId = scenario.workspace().getId();
        jdbc.update(
                "DELETE FROM review_item WHERE workspace_id=? AND (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM review_check WHERE id=?)",
                workspaceId,
                check.getId());
        var read = facts(List.of(stored(check)));

        historical("DELETE FROM review_check WHERE workspace_id=? AND id=?", workspaceId, check.getId());

        assertThat(authorization.permitsAllHistory(workspaceId, read, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    /** A person-data request in {@code state} whose frozen selection names the check for deletion. */
    private UUID erasureSelecting(ReviewCheck check, String state) {
        UUID request = UUID.randomUUID();
        var selections = json.createObjectNode();
        selections
                .putObject("review_check")
                .putArray("rows")
                .addObject()
                .putObject("columns")
                .put("id", check.getId().toString())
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
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        migrated(check);
        var subject = "unlinked-" + UUID.randomUUID();
        copied(check, true, subject);
        var providerId = provider();
        assertThat(authorization.permitsHistory(
                        scenario.workspace().getId(), check.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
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
                        scenario.workspace().getId(), check.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    @Test
    void shouldReadACurrentResultForAiAfterAPersonItQuotesChoosesNoAiOrIsBlockedUntilThatPersonIsErased() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        long workspaceId = scenario.workspace().getId();
        var quoted = data.member(workspaceId);
        identity(quoted);
        copied(check, true, "history-" + quoted.getId());
        var purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        assertThat(authorization.permits(workspaceId, check.getId(), purpose)).isTrue();

        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", quoted.getId());
        assertThat(authorization.permits(workspaceId, check.getId(), purpose)).isTrue();
        jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", quoted.getId());
        assertThat(authorization.permits(workspaceId, check.getId(), purpose)).isTrue();
        jdbc.update("UPDATE account SET status='DELETING' WHERE id=?", quoted.getId());
        assertThat(authorization.permits(workspaceId, check.getId(), purpose)).isFalse();
    }

    @Test
    void shouldCountAMigratedStandingOfANoAiDeveloperWhileEveryProcessingReadStillRefusesIt() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now().minusSeconds(60));
        migrated(check);
        long workspaceId = scenario.workspace().getId();
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?",
                scenario.account().getId());
        var row = stored(check);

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
    void shouldClassifyMigratedEvidenceBeforeReplacedResultsAndMissingProof() {
        var at = Instant.now().minusSeconds(60);
        var legacy = data.check(scenario, CheckOutcome.NOT_MET, at);
        long ws = legacy.getWorkspaceId();
        historical(
                "UPDATE review_check SET evidence_version=0,practice_version_id=NULL WHERE workspace_id=? AND id=?",
                ws,
                legacy.getId());
        var replaced = data.check(scenario, CheckOutcome.NOT_MET, at.plusSeconds(1));
        historical("UPDATE review_check SET facts=NULL WHERE workspace_id=? AND id=?", ws, replaced.getId());
        var missing = data.check(scenario, CheckOutcome.NOT_MET, at.plusSeconds(2));
        historical("UPDATE review_check SET facts=NULL WHERE workspace_id=? AND id=?", ws, missing.getId());
        for (var state : Currentness.values()) {
            var filter = new CheckQueryFilter(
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
                case STALE -> List.of(replaced.getId());
                case UNVERIFIABLE -> List.of(missing.getId(), legacy.getId());
            };
            assertThat(checks.list(ws, filter, CheckSort.NEWEST, false, PageRequest.ofSize(3))
                            .getContent())
                    .extracting(ReviewCheck::getId)
                    .containsExactlyElementsOf(expected);
            assertThat(checks.countMatching(ws, filter, false)).isEqualTo(expected.size());
        }
    }

    @Test
    void shouldSkipUnpinnedMigratedResultsBeforePagingHistory(@Autowired CheckHistoryRepository history) {
        var pinned = data.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(60));
        var legacy = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        long workspace = legacy.getWorkspaceId();
        migrated(legacy);
        historical(
                "UPDATE review_check SET practice_version_id=NULL WHERE workspace_id=? AND id=?", workspace, legacy.getId());

        var page = PageRequest.ofSize(1);
        long account = Objects.requireNonNull(scenario.account().getId());
        assertThat(history.forDeveloper(workspace, account, Instant.EPOCH, page))
                .extracting(ReviewCheck::getId)
                .containsExactly(pinned.getId());
        assertThat(history.forItem(workspace, legacy.getItemId(), legacy.getPracticeId(), page))
                .extracting(ReviewCheck::getId)
                .containsExactly(pinned.getId());
    }

    @Test
    void shouldCountAnUnpinnedMigratedStandingButRefuseAVersionOfAnotherWorkspace() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(60));
        migrated(check);
        long workspaceId = scenario.workspace().getId();
        historical(
                "UPDATE review_check SET practice_version_id=NULL WHERE workspace_id=? AND id=?",
                workspaceId,
                check.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(check))), Instant.now()))
                .containsExactly(check.getId());

        var foreign = Objects.requireNonNull(
                data.scenario().practice().getCurrentVersion().getId());
        historical(
                "UPDATE review_check SET practice_version_id=? WHERE workspace_id=? AND id=?",
                foreign,
                workspaceId,
                check.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(check))), Instant.now()))
                .isEmpty();

        historical(
                "UPDATE review_check SET practice_version_id=? WHERE workspace_id=? AND id=?",
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId()),
                workspaceId,
                check.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(check))), Instant.now()))
                .containsExactly(check.getId());
        jdbc.update(
                "INSERT INTO check_mark(id,workspace_id,check_id,kind,reason,created_at)"
                        + " VALUES (?,?,?,'INCORRECT','Wrong verdict',now() - interval '1 minute')",
                UUID.randomUUID(),
                workspaceId,
                check.getId());
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(stored(check))), Instant.now()))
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
        // Read row by row, the four extra checks would add two assignment queries each.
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
        copied(rows.getLast(), true);
        var stored = rows.stream().map(this::stored).toList();
        var batch = new ArrayList<>(stored);
        batch.add(data.check(data.scenario(), CheckOutcome.MET, Instant.now()));

        boolean anyAdmitted = false;
        for (var purpose : SourceUsePurpose.values()) {
            var current = stored.stream()
                    .filter(row -> authorization.permits(workspaceId, row.getId(), purpose))
                    .map(ReviewCheck::getId)
                    .collect(Collectors.toSet());
            var history = stored.stream()
                    .filter(row -> authorization.permitsHistory(workspaceId, row.getId(), purpose))
                    .map(ReviewCheck::getId)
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
    void shouldKeepPermittedFeedbackRequestCostBoundedWithRealEvidenceAuthorization() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        copied(check, true);
        identity(scenario.account());
        assertThat(visibility.permitsHistory(
                        scenario.workspace().getId(),
                        facts(List.of(stored(check))),
                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .containsExactly(check.getId());
        // Several feedback entries can quote the same check; authorization must read that support once.
        for (int index = 0; index < 2; index++) visibleFeedback(check);
        var small = measuredFeedbackPage(2);
        for (int index = 2; index < 8; index++) visibleFeedback(check);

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

    private void visibleFeedback(ReviewCheck check) {
        var id = UUID.randomUUID();
        jdbc.update(
                """
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED','Visible feedback.',now(),now())
            """,
                id,
                scenario.workspace().getId(),
                check.getReviewId(),
                check.getItemId(),
                check.getItemId(),
                scenario.workspace().getId(),
                check.getAboutAccountId());
        jdbc.update(
                """
            INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)
            VALUES(?,?,?,?,?,0)
            """, UUID.randomUUID(), scenario.workspace().getId(), id, check.getId(), check.getAboutAccountId());
    }

    @ParameterizedTest
    @CsvSource({"PRACTICE_PAGE,0", "CONVERSATION,0", "ON_WORK,0", "PRACTICE_PAGE,1", "CONVERSATION,1", "ON_WORK,1"})
    void shouldShowEachFeedbackToAnAdminExceptThatOfAConversation(
            FeedbackDestination destination, int evidenceVersion) {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        if (evidenceVersion == 0) migrated(check);
        copied(check, true);
        identity(scenario.account());
        var feedbackId = UUID.randomUUID();
        String body = "Private feedback sentinel";
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at,checks) "
                        + "VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,?,'DELIVERED',?,now(),now(),'{}')",
                feedbackId,
                scenario.workspace().getId(),
                check.getReviewId(),
                scenario.item().getId(),
                scenario.item().getId(),
                scenario.workspace().getId(),
                scenario.account().getId(),
                destination.name(),
                body);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal) VALUES (?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                feedbackId,
                check.getId(),
                scenario.account().getId());
        if (destination == FeedbackDestination.CONVERSATION) {
            jdbc.update(
                    "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_posted_at) VALUES (gen_random_uuid(),?,?,'CHAT_TURN',0,'POSTED',now())",
                    scenario.workspace().getId(),
                    feedbackId);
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
        var list = get(operator, "/practices/reviews/feedback?reviewId=" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody();
        if (destination == FeedbackDestination.CONVERSATION) {
            list.jsonPath("$.totalElements").isEqualTo(0).jsonPath("$.content").isEmpty();
            get(operator, "/practices/reviews/feedback/" + feedbackId)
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
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        copied(check, true);
        identity(scenario.account());
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at,checks) "
                        + "SELECT ?,workspace_id,?,id,kind,?,'PRACTICE_PAGE','DELIVERED','Feedback',now(),now(),'{}' FROM item WHERE id=?",
                id,
                check.getReviewId(),
                scenario.account().getId(),
                scenario.item().getId());
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal) VALUES (?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                id,
                check.getId(),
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

    /** The review item names the people whose words the check's review copied. */
    private void copied(ReviewCheck check, boolean complete, String... subjects) {
        data.recordCustody(
                check,
                new HistoryCustody(
                        complete,
                        false,
                        Arrays.stream(subjects)
                                .map(subject -> new PersonCopyIdentity("GITHUB", "https://github.com", subject, null))
                                .toList(),
                        List.of(),
                        List.of()));
    }

    /**
     * {@code size} checks of one practice on one work, each replaced by the next. All but the newest are then carried
     * over as earlier reviews.
     */
    private List<ReviewCheck> chain(int size) {
        var start = Instant.now().minusSeconds(3600);
        List<ReviewCheck> chain = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            var at = start.plusSeconds(60L * index);
            chain.add(data.check(scenario, index % 2 == 0 ? CheckOutcome.NOT_MET : CheckOutcome.MET, at));
        }
        chain.subList(0, size - 1).forEach(this::migrated);
        return chain.stream().map(this::stored).toList();
    }

    /** What reading each row on its own permits: the answer a read of many must match. */
    private Set<UUID> singleReads(long workspaceId, List<ReviewCheck> rows) {
        return rows.stream()
                .filter(row -> authorization
                        .permitsHumanStanding(workspaceId, facts(List.of(row)))
                        .contains(row.getId()))
                .map(ReviewCheck::getId)
                .collect(Collectors.toSet());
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

    private ReviewCheck stored(ReviewCheck check) {
        return checks.findByIdAndWorkspaceId(
                        check.getId(), scenario.workspace().getId())
                .orElseThrow();
    }

    private void historical(String update, Object... arguments) {
        // Only migration writes these historical rows; ordinary writes keep their guards.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(update, arguments);
        });
    }

    private void migrated(ReviewCheck check) {
        historical(
                "UPDATE review_check SET evidence_version=0 WHERE workspace_id=? AND id=?",
                scenario.workspace().getId(),
                check.getId());
    }
}
