package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.AccountDeletionAdmission;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.check.CheckMarkService;
import de.tum.cit.aet.hephaestus.reviews.check.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.check.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Checks;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * A check of migrated history has no copy record, so nothing tells whose words it holds. A person's erasure
 * clears its text, and the text of its quotes, problems and marks, in each workspace where the person was active, and
 * keeps its facts. It removes the feedback of migrated history there, with its copies. The person's own migrated checks
 * go as before.
 */
class MigratedCheckErasureIntegrationTest extends BaseIntegrationTest {
    private static final String MIGRATED_SUMMARY = "Migrated summary of the other developer";
    private static final String MIGRATED_EXPLANATION = "Migrated explanation that quotes a reviewer";
    private static final String MIGRATED_FEEDBACK = "Migrated feedback for the other developer";
    private static final String COPY_BODY = "Explain the added line.";
    private static final String POSTED_COMMENT =
            "https://gitlab.migrated.example/group/project/-/merge_requests/7#note_1";

    /** The facts that the erasure keeps on a migrated check. */
    private static final String FACTS =
            "SELECT jsonb_build_object('practice',practice_id,'version',practice_version_id,"
                    + "'itemKind',item_kind,"
                    + "'item',item_id,'revision',revision,'about',about_account_id,'role',about_role,"
                    + "'outcome',outcome,'sourceKinds',source_kinds,'recordedAt',recorded_at,"
                    + "'evidenceVersion',evidence_version,'review',review_id)::text FROM review_check WHERE id=?";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PracticesPersonDataCatalog practices;

    @Autowired
    private AccountDeletionAdmission admission;

    @Autowired
    private CheckRepository checks;

    @Autowired
    private Checks holds;

    @Autowired
    private CheckMarkService marks;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private CheckPresentation presentation;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository identityProviders;

    private Scenario scenario;
    private Scenario otherDeveloper;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        var developer = data.member(Objects.requireNonNull(scenario.workspace().getId()));
        otherDeveloper = new Scenario(
                scenario.workspace(),
                developer,
                scenario.practice(),
                data.onOtherWork(scenario).item());
    }

    @Test
    void shouldClearTheTextOfMigratedResultsInTheWorkspacesOfTheErasedPerson() {
        var migrated = migrated(otherDeveloper);
        UUID mark = data.mark(migrated, CheckMarkKind.INCORRECT, developerId()).getId();
        jdbc.update(
                "UPDATE check_mark SET removed_at=created_at+interval '1 minute',"
                        + "removal_reason='The reviewer withdrew the mark.' WHERE id=?",
                mark);
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE evidence SET call='read-1',writer_keys='{writer}',writer_account_ids='{161803}' WHERE check_id=?",
                migrated.getId()));
        String facts = facts(migrated);
        List<@Nullable String> problemFacts = problemFacts(migrated);
        List<@Nullable String> quoteFacts = quoteFacts(migrated);
        assertThat(quoteFacts).isNotEmpty();

        erase(new PersonScope(scenario.account().getId(), List.of(), List.of(), List.of("pull_request")));

        assertThat(facts(migrated)).as("the migrated check keeps its facts").isEqualTo(facts);
        assertThat(jdbc.queryForMap(
                        "SELECT summary,explanation,warrants::text,example_note,facts::text FROM review_check WHERE id=?",
                        migrated.getId()))
                .containsEntry("summary", PracticesPersonDataCatalog.ERASED_TEXT)
                .containsEntry("explanation", null)
                .containsEntry("warrants", null)
                .containsEntry("example_note", null)
                .containsEntry("facts", null);
        assertThat(problemFacts(migrated)).as("its problems keep their facts").isEqualTo(problemFacts);
        assertThat(count(
                        "SELECT count(*) FROM finding WHERE check_id=?"
                                + " AND num_nonnulls(statement,explanation,basis,next_step)>0",
                        migrated.getId()))
                .as("no words about a problem stay")
                .isZero();
        assertThat(quoteFacts(migrated))
                .as("each quote keeps its source kind and its digests")
                .isEqualTo(quoteFacts);
        assertThat(count(
                        "SELECT count(*) FROM evidence WHERE check_id=? AND num_nonnulls(quote,source_path,path,"
                                + "part_native_id,part_scope,part_label,call,writer_keys,writer_account_ids)>0",
                        migrated.getId()))
                .as("no quote keeps its text, its place, its call or its writers")
                .isZero();
        assertThat(jdbc.queryForMap("SELECT reason,removal_reason,kind FROM check_mark WHERE id=?", mark))
                .containsEntry("reason", PracticesPersonDataCatalog.ERASED_TEXT)
                .containsEntry("removal_reason", PracticesPersonDataCatalog.ERASED_TEXT)
                .containsEntry("kind", "INCORRECT");
    }

    /** Each step commits on its own, so a writer can hold a check between two steps. It still learns of the mark. */
    @Test
    void shouldKeepTheMarkOfAResultUntilTheResultIsDeleted() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)));
        data.mark(check, CheckMarkKind.INCORRECT, developerId());
        var frozen = select(person());

        for (var store : inOrder()) {
            erase(store, frozen, person());
            assertThat(held(check))
                    .as("after the step %s", store.store())
                    .isIn(new Checks.Held.MarkedIncorrect(), new Checks.Held.Deleted());
        }

        assertThat(held(check)).isEqualTo(new Checks.Held.Deleted());
    }

    /**
     * The removal of a mark holds the check, and then changes the mark. A step that changed the mark first would hold
     * what the removal waits for, and wait for the check. The check has no problem, so only the order of the step
     * itself makes it wait.
     */
    @Test
    void shouldClearTheTextOfAResultWhoseMarkIsBeingRemoved() {
        var migrated = migrated(otherDeveloper, CheckOutcome.MET);
        UUID mark = data.mark(migrated, CheckMarkKind.INCORRECT, developerId()).getId();
        var frozen = select(person());
        var texts = inOrder().stream()
                .filter(store -> store.store().equals("migrated_check_text"))
                .findFirst()
                .orElseThrow();

        var outcome = meetings.meet(
                Tx.stopping(
                        () -> transactions.execute(status -> {
                            jdbc.queryForList(
                                    "SELECT id FROM review_check WHERE id=? FOR NO KEY UPDATE", migrated.getId());
                            return marks.remove(
                                    migrated.getWorkspaceId(),
                                    migrated.getId(),
                                    mark,
                                    developerId(),
                                    "The reviewer withdrew the mark.");
                        }),
                        "FOR NO KEY UPDATE"),
                Tx.running(() -> erase(texts, frozen, person())));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(summary(migrated)).isEqualTo(PracticesPersonDataCatalog.ERASED_TEXT);
        assertThat(jdbc.queryForMap("SELECT reason,removal_reason FROM check_mark WHERE id=?", mark))
                .containsEntry("reason", PracticesPersonDataCatalog.ERASED_TEXT)
                .containsEntry("removal_reason", PracticesPersonDataCatalog.ERASED_TEXT);
    }

    @Test
    void shouldKeepAMigratedResultInAWorkspaceWhereTheErasedPersonWasNeverActive() {
        var elsewhere = data.scenario();
        var migrated = migrated(elsewhere);

        erase(person());

        assertThat(summary(migrated)).isEqualTo(MIGRATED_SUMMARY);
        assertThat(jdbc.queryForObject(
                        "SELECT explanation FROM review_check WHERE id=?", String.class, migrated.getId()))
                .isEqualTo(MIGRATED_EXPLANATION);
    }

    @Test
    void shouldClearAMigratedResultInAWorkspaceThatTheErasedPersonLeft() {
        var left = data.scenario();
        var migrated = migrated(left);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,joined_at,left_at)"
                        + " VALUES (?,?,CURRENT_TIMESTAMP-interval '1 day',CURRENT_TIMESTAMP)",
                left.workspace().getId(),
                scenario.account().getId());

        erase(person());

        assertThat(summary(migrated)).isEqualTo(PracticesPersonDataCatalog.ERASED_TEXT);
    }

    @Test
    void shouldKeepTheTextOfAResultOfTheCurrentModelThatHasNoCopyOfThePerson() {
        var current = data.check(otherDeveloper, CheckOutcome.NOT_MET, Instant.now());

        erase(person());

        assertThat(summary(current)).isEqualTo("Recorded check");
        assertThat(jdbc.queryForObject("SELECT statement FROM finding WHERE check_id=?", String.class, current.getId()))
                .isEqualTo("A recorded problem");
    }

    @Test
    void shouldKeepTheAuthorsMigratedResultWhenErasingTheReviewer() {
        var check = migrated(otherDeveloper);
        long reviewer = Objects.requireNonNull(scenario.account().getId());
        var review = check.getReviewId();
        ReviewPeopleFixtures.name(jdbc, review, reviewer, AboutRole.REVIEWER);
        long admin = administrator();
        UUID request = personData.preview(admin, reviewer, List.of()).request().getId();
        personData.requestErasure(request, admin, false, false);

        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", check.getId()))
                .as("the check belongs to the author, not the reviewer")
                .isOne();
    }

    @Test
    void shouldDeleteTheErasedPersonsOwnMigratedCheck() {
        var own = migrated(scenario);

        erase(person());

        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", own.getId()))
                .isZero();
    }

    /**
     * Migrated feedback goes with its copies through the feedback copy store: its comment on the work is in the
     * erasure report for an administrator to delete.
     */
    @Test
    void shouldDeleteMigratedFeedbackWithItsCopiesAndListItsCommentOnTheWork() {
        var migrated = migrated(otherDeveloper);
        UUID feedback = migratedFeedback(migrated);
        UUID copy = postedCopy(feedback, migrated.getWorkspaceId());
        var person = person();
        var frozen = select(person);

        assertThat(feedbackCopies().externalDeliveries(Objects.requireNonNull(frozen.get("feedback_copy"))))
                .containsExactly(new ExternalDelivery(migrated.getWorkspaceId(), POSTED_COMMENT));

        eraseInOrder(frozen, person);

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isZero();
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", migrated.getId()))
                .as("the migrated check stays, without its text")
                .isOne();
    }

    /** A migrated copy whose write started and never confirmed stops the erasure until its delivery is checked. */
    @Test
    void shouldNameAnUnresolvedMigratedCopyAndItsDeliveryCheckWhenTheErasureWaitsForIt() {
        var migrated = migrated(otherDeveloper);
        UUID feedback = migratedFeedback(migrated);
        UUID copy = startedCopy(feedback, migrated.getWorkspaceId());
        var frozen = select(person());

        assertThatThrownBy(
                        () -> feedbackCopies().externalDeliveries(Objects.requireNonNull(frozen.get("feedback_copy"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Feedback copy " + copy)
                .hasMessageContaining("of feedback " + feedback)
                .hasMessageContaining("in review " + migrated.getReviewId())
                .hasMessageContaining("(workspace " + migrated.getWorkspaceId() + ")")
                .hasMessageContaining("select Check delivery");
    }

    /**
     * A member deletes their account while another developer's migrated copy, in a workspace that the member left, has
     * an unresolved provider write. The erasure is admitted with its hold and waits for an administrator, whose request
     * page names the copy. Resume names it again until its delivery check settles it, and then finishes the erasure.
     */
    @Test
    void shouldAdmitAnAccountDeletionThatWaitsForAnUnresolvedMigratedCopy() {
        var left = data.scenario();
        long member = Objects.requireNonNull(scenario.account().getId());
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,joined_at,left_at)"
                        + " VALUES (?,?,CURRENT_TIMESTAMP-interval '1 day',CURRENT_TIMESTAMP)",
                left.workspace().getId(),
                member);
        var migrated = migrated(left);
        UUID feedback = migratedFeedback(migrated);
        UUID copy = startedCopy(feedback, migrated.getWorkspaceId());
        long provider = Objects.requireNonNull(identityProviders
                .saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.migrated-admission.example"))
                .getId());
        jdbc.update(
                "INSERT INTO identity(account_id,provider_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,'4711','',now(),'MANUAL')",
                member,
                provider);

        assertThat(admission.requestDeletion(member))
                .as("the member learns only that an instance admin finishes the deletion")
                .isEqualTo(AccountDeletionAdmission.Finish.INSTANCE_ADMIN);

        UUID request = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?",
                UUID.class,
                Long.toString(member)));
        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .as("the request page names the copy and its delivery check")
                .contains(new PersonDataService.ListedCopy(
                        migrated.getWorkspaceId(),
                        FeedbackCopyCleanupCustody.unresolvedLocator(
                                feedback.toString(), copy.toString(), FeedbackCopyKind.LINE_NOTE),
                        PersonDataService.CopyHandler.ADMINISTRATOR));
        assertThat(count("SELECT count(*) FROM identity_restriction WHERE active_request_id=?", request))
                .as("the hold is in place")
                .isOne();
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id=?", String.class, member))
                .isNotEqualTo("DELETED");
        assertThat(summary(migrated)).as("nothing is erased yet").isEqualTo(MIGRATED_SUMMARY);

        long administrator = administrator();
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, true))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Feedback copy " + copy)
                .hasMessageContaining("select Check delivery");
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);

        // The delivery check proved the copy absent.
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET state='FAILED',readback='ABSENT' WHERE copy_id=?", copy);
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(summary(migrated)).isEqualTo(PracticesPersonDataCatalog.ERASED_TEXT);
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isZero();
    }

    /**
     * The erasure asks for the delivery check itself. When the provider gives no answer, for example because the app
     * is gone, an administrator finishes the erasure, and its record says that the copy may still exist.
     */
    @Test
    void shouldLetAnAdministratorDecideOnlyAfterTheCheckOfTheCopyGotNoAnswer() {
        long member = Objects.requireNonNull(scenario.account().getId());
        var migrated = migrated(otherDeveloper);
        UUID feedback = migratedFeedback(migrated);
        UUID copy = startedCopy(feedback, migrated.getWorkspaceId());
        assertThat(admission.requestDeletion(member)).isEqualTo(AccountDeletionAdmission.Finish.INSTANCE_ADMIN);
        UUID request = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?",
                UUID.class,
                Long.toString(member)));
        assertThat(checks(feedback)).as("the admission asked for the check").isOne();
        long administrator = administrator();
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, true))
                .as("no choice while the check can still answer")
                .isInstanceOf(PersonDataCopyUnresolved.class);
        assertThat(checks(feedback)).as("the check still waits").isOne();

        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE agent_action SET state='UNCERTAIN',seen='UNKNOWN',payload=NULL,leased_until=NULL,ended_at=clock_timestamp(),"
                        + "stop_reason='WRITE_UNCONFIRMED' WHERE starts_with(idempotency_key,?)",
                "feedback:" + feedback + ":"));

        String listed = "feedback-copy:" + copy;
        assertThat(personData.get(request).copies()).singleElement().satisfies(line -> {
            assertThat(line.locator()).startsWith(listed);
            assertThat(line.handler()).isEqualTo(PersonDataService.CopyHandler.ADMINISTRATOR);
        });
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, true))
                .as("the page shows the copy before the choice counts")
                .isInstanceOf(ResponseStatusException.class)
                .isNotInstanceOf(PersonDataCopyUnresolved.class);
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .as("the copy needs a choice")
                .isInstanceOf(ResponseStatusException.class);

        personData.requestErasure(request, administrator, false, true);
        assertThat(jdbc.queryForObject(
                        "SELECT listed_copies_json::text FROM person_data_request WHERE id=?", String.class, request))
                .as("the record names the copy")
                .contains(listed);
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isZero();
        assertThat(count(
                        "SELECT count(*) FROM privacy_journal WHERE kind='PERSON_ERASED' AND erasure_request_id=?"
                                + " AND (refs->>'externalCopiesUnconfirmed')::boolean",
                        request))
                .as("the journal keeps that a copy may still exist")
                .isPositive();
    }

    private int checks(UUID feedback) {
        return Math.toIntExact(count(
                "SELECT count(*) FROM agent_action WHERE state='ADMITTED' AND starts_with(idempotency_key,?)",
                "feedback:" + feedback + ":"));
    }

    /**
     * A person without an account, known by the source ids of their work, was active in each workspace that holds an
     * item of those sources.
     */
    @Test
    void shouldClearAMigratedResultInAWorkspaceThatHoldsAnItemOfTheErasedPersonsSources() {
        var elsewhere = data.scenario();
        var migrated = migrated(data.onOtherWork(elsewhere));
        var unrelated = migrated(data.scenario());

        erase(new PersonScope(
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(Objects.requireNonNull(elsewhere.item().getSourceId()))));

        assertThat(summary(migrated)).isEqualTo(PracticesPersonDataCatalog.ERASED_TEXT);
        assertThat(summary(unrelated)).isEqualTo(MIGRATED_SUMMARY);
    }

    @Test
    void shouldFindMigratedFeedbackUsingOnlyTheIdentityKeptByTheUpgrade() {
        var provider = identityProviders.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://former-reader.example"));
        var marked = migratedFeedback(migrated(otherDeveloper));
        var cited = feedbackOnMigratedCheck(migrated(data.onOtherWork(otherDeveloper)));
        var unrelated = migratedFeedback(migrated(data.scenario()));
        jdbc.update("""
            INSERT INTO feedback_copied_identity(workspace_id,feedback_id,provider_origin,provider_type,subject,only_named)
            SELECT workspace_id,id,?,'GITLAB','former-reader',true FROM feedback WHERE id IN (?,?)
            """, provider.getServerUrl(), marked, cited);

        erase(new PersonScope(
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "former-reader", null)),
                List.of()));

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", marked)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", cited)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", unrelated)).isOne();
    }

    @Test
    void shouldKeepFeedbackWithItsOwnCopyRecordWhenAnImportLostItsEvidence() {
        var check = migrated(otherDeveloper);
        UUID feedback = feedbackOnMigratedCheck(check);
        jdbc.update("UPDATE feedback SET copied_identities_recorded=true WHERE id=?", feedback);
        UUID copy = postedCopy(feedback, check.getWorkspaceId());

        erase(person());

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isOne();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isOne();
    }

    @Test
    void shouldDeleteFeedbackThatRestsOnAMigratedCheck() {
        var migrated = migrated(otherDeveloper);
        UUID feedback = feedbackOnMigratedCheck(migrated);

        erase(person());

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isZero();
    }

    @Test
    void shouldExportNoTextOfAnotherDevelopersMigratedResultOrFeedback() {
        var migrated = migrated(otherDeveloper);
        UUID feedback = migratedFeedback(migrated);
        postedCopy(feedback, migrated.getWorkspaceId());

        var exported = export(person());

        assertThat(exported.get("migrated_check_text")).singleElement().satisfies(row -> {
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id");
            assertThat(row.path("id").asString()).isEqualTo(migrated.getId().toString());
        });
        assertThat(exported.get("feedback"))
                .filteredOn(row -> row.path("id").asString().equals(feedback.toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        assertThat(exported.toString())
                .doesNotContain(MIGRATED_SUMMARY)
                .doesNotContain(MIGRATED_EXPLANATION)
                .doesNotContain(MIGRATED_FEEDBACK)
                .doesNotContain(COPY_BODY);
    }

    @Test
    void shouldChangeNothingWhenThePersonIsErasedAgain() {
        var migrated = migrated(otherDeveloper);
        data.mark(migrated, CheckMarkKind.INCORRECT, developerId());
        erase(person());
        String check = row("review_check", "id", migrated.getId());
        String problems = row("finding", "check_id", migrated.getId());
        String quotes = row("evidence", "check_id", migrated.getId());
        String marks = row("check_mark", "check_id", migrated.getId());

        var again = select(person());
        assertThat(Objects.requireNonNull(again.get("migrated_check_text")).rows())
                .as("a cleared check holds no text to select")
                .isEmpty();
        eraseInOrder(again, person());

        assertThat(row("review_check", "id", migrated.getId())).isEqualTo(check);
        assertThat(row("finding", "check_id", migrated.getId())).isEqualTo(problems);
        assertThat(row("evidence", "check_id", migrated.getId())).isEqualTo(quotes);
        assertThat(row("check_mark", "check_id", migrated.getId())).isEqualTo(marks);
    }

    /** The evidence of a migrated check whose source kinds the upgrade could not record stays withheld. */
    @Test
    void shouldKeepAMigratedResultWithheldWhenItsSourceKindsAreNotRecorded() {
        var migrated = migrated(otherDeveloper);
        asOwnerOfHistory(() -> jdbc.update("UPDATE review_check SET source_kinds=NULL WHERE id=?", migrated.getId()));

        erase(person());

        var erased = checks.findByIdAndWorkspaceId(migrated.getId(), migrated.getWorkspaceId())
                .orElseThrow();
        assertThat(erased.sourceKinds())
                .as("the erasure claims no complete list of sources")
                .isNull();
        assertThat(presentation.evidence(erased, true, QuoteAccess.CLOSED))
                .as("the check serves no evidence, so the sheet says it was withheld")
                .isNull();
        assertThat(presentation.example(erased, true, QuoteAccess.CLOSED)).isNull();
    }

    @Test
    void shouldAdmitOnlyTheRedactionOfAMigratedResultsText() {
        var migrated = migrated(otherDeveloper);
        var met = migrated(onOtherWork(), CheckOutcome.MET);
        var current = data.check(onOtherWork(), CheckOutcome.NOT_MET, Instant.now());
        String redaction = "UPDATE review_check SET summary='" + PracticesPersonDataCatalog.ERASED_TEXT
                + "',explanation=NULL,warrants=NULL,example_note=NULL,facts=NULL";

        assertThatThrownBy(() ->
                        jdbc.update("UPDATE review_check SET summary='Another summary' WHERE id=?", migrated.getId()))
                .as("another text")
                .hasMessageContaining("check facts are immutable");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE review_check SET summary=NULL,explanation=NULL,warrants=NULL,example_note=NULL,facts=NULL"
                                + " WHERE id=?",
                        met.getId()))
                .as("a summary removed instead of replaced")
                .hasMessageContaining("check facts are immutable");
        assertThatThrownBy(() -> jdbc.update(redaction + ",revision='another version' WHERE id=?", migrated.getId()))
                .as("the redaction with a change of a fact")
                .hasMessageContaining("check facts are immutable");
        assertThatThrownBy(() -> jdbc.update(redaction + " WHERE id=?", current.getId()))
                .as("the redaction of a check of the current model")
                .hasMessageContaining("check facts are immutable");

        assertThat(jdbc.update(redaction + " WHERE id=?", migrated.getId())).isOne();
        assertThat(summary(migrated))
                .as("ck_check_summary accepts the fixed text of a check that is not met")
                .isEqualTo(PracticesPersonDataCatalog.ERASED_TEXT);
        assertThat(summary(current)).isEqualTo("Recorded check");
    }

    /** A check of the scenario's developer that is not met, written as the 1.0 upgrade migrated it, with a problem. */
    private ReviewCheck migrated(Scenario of) {
        return migrated(of, CheckOutcome.NOT_MET);
    }

    private ReviewCheck migrated(Scenario of, CheckOutcome outcome) {
        var check = data.check(of, outcome, Instant.now().minus(Duration.ofHours(1)));
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review_check SET evidence_version=0,summary=?,explanation=? WHERE id=?",
                MIGRATED_SUMMARY,
                MIGRATED_EXPLANATION,
                check.getId()));
        return check;
    }

    /** Feedback in the shape of the 1.0 upgrade: its review carries the marker, and it rests on no basis row. */
    private UUID migratedFeedback(ReviewCheck check) {
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review SET checks=checks||CAST('{\"MIGRATION\":{\"jobStatus\":\"COMPLETED\"}}' AS jsonb)"
                        + " WHERE id=? AND workspace_id=?",
                check.getReviewId(),
                check.getWorkspaceId()));
        return feedback(check);
    }

    /** Feedback without a marker that rests on a migrated check. */
    private UUID feedbackOnMigratedCheck(ReviewCheck check) {
        UUID id = feedback(check);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                check.getWorkspaceId(),
                id,
                check.getId(),
                check.getAboutAccountId());
        return id;
    }

    private UUID feedback(ReviewCheck check) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at,delivered_at) VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED',?,?,?)",
                id,
                check.getWorkspaceId(),
                check.getReviewId(),
                check.getItemId(),
                check.getItemId(),
                check.getWorkspaceId(),
                check.getAboutAccountId(),
                MIGRATED_FEEDBACK,
                Timestamp.from(Instant.now()),
                Timestamp.from(Instant.now()));
        return id;
    }

    /** The feedback's summary comment, posted on the work. */
    private UUID startedCopy(UUID feedback, long workspaceId) {
        UUID copy = FeedbackIds.copy(feedback, FeedbackCopyKind.LINE_NOTE, 0);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,state,write_key,write_marker,write_started_at,created_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'LINE_NOTE',0,?,'src/retry.ts',1,1,'NEW','WRITE_STARTED',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker,write_started_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','UNKNOWN',
                       state,write_key,write_marker,write_started_at FROM sample JOIN stored USING(id)
                """,
                        copy,
                        workspaceId,
                        feedback,
                        COPY_BODY,
                        copy.toString(),
                        FeedbackTestMarkers.copyMarker(copy));
        return copy;
    }

    private PersonDataContributor feedbackCopies() {
        return practices.contributors().stream()
                .filter(store -> store.store().equals("feedback_copy"))
                .findFirst()
                .orElseThrow();
    }

    private UUID postedCopy(UUID feedback, long workspaceId) {
        UUID copy = FeedbackIds.copy(feedback, FeedbackCopyKind.LINE_NOTE, 0);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,state,write_key,write_marker,write_started_at,external_url,created_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'LINE_NOTE',0,?,'src/retry.ts',1,1,'NEW','POSTED',?,?,CURRENT_TIMESTAMP,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker,write_started_at,external_url,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_key,write_marker,write_started_at,external_url,posted_at FROM sample JOIN stored USING(id)
                """,
                        copy,
                        workspaceId,
                        feedback,
                        COPY_BODY,
                        copy.toString(),
                        FeedbackTestMarkers.copyMarker(copy),
                        POSTED_COMMENT);
        return copy;
    }

    /** The other developer on new work, where no check replaces another one. */
    private Scenario onOtherWork() {
        return new Scenario(
                otherDeveloper.workspace(),
                otherDeveloper.account(),
                otherDeveloper.practice(),
                data.onOtherWork(otherDeveloper).item());
    }

    private long administrator() {
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }

    private long developerId() {
        return Objects.requireNonNull(otherDeveloper.account().getId());
    }

    /** The erased person: the scenario's developer, a member of its workspace, as the resolver finds their account. */
    private PersonScope person() {
        return new PersonScope(scenario.account().getId(), List.of(), List.of());
    }

    private String facts(ReviewCheck check) {
        return Objects.requireNonNull(jdbc.queryForObject(FACTS, String.class, check.getId()));
    }

    private List<@Nullable String> problemFacts(ReviewCheck check) {
        return jdbc.queryForList(
                "SELECT jsonb_build_object('problem',problem_id,'seen',seen,'position',position,'severity',severity)::text"
                        + " FROM finding WHERE check_id=? ORDER BY position",
                String.class,
                check.getId());
    }

    private List<@Nullable String> quoteFacts(ReviewCheck check) {
        return jdbc.queryForList(
                "SELECT jsonb_build_object('problem',problem_id,'use',use,'source',source,'revision',revision,"
                        + "'digest',digest,'sourceDigest',source_digest)::text"
                        + " FROM evidence WHERE check_id=? ORDER BY ordinal",
                String.class,
                check.getId());
    }

    private String summary(ReviewCheck check) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT summary FROM review_check WHERE id=?", String.class, check.getId()));
    }

    private String row(String table, String column, UUID id) {
        return String.join(
                "\n",
                jdbc.queryForList(
                        "SELECT to_jsonb(t)::text FROM " + table + " t WHERE " + column
                                + "=? ORDER BY to_jsonb(t)::text",
                        String.class,
                        id));
    }

    /** Writes rows that only the 1.0 upgrade writes, past the triggers that guard them. */
    private void asOwnerOfHistory(Runnable write) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            write.run();
        });
    }

    /** What a person export holds for each store. */
    private Map<String, List<JsonNode>> export(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(
                        PersonDataContributor::store,
                        store -> Objects.requireNonNull(transactions.execute(
                                status -> PersonDataBundles.records(store, store.select(person), person)))));
    }

    private void erase(PersonScope person) {
        eraseInOrder(select(person), person);
    }

    private Map<String, PersonDataSelection> select(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(person)));
    }

    /** Erases each store in its order and in its own transaction, as the request's steps do. */
    private void eraseInOrder(Map<String, PersonDataSelection> frozen, PersonScope person) {
        inOrder().forEach(store -> erase(store, frozen, person));
    }

    private List<PersonDataContributor> inOrder() {
        return practices.contributors().stream()
                .sorted(Comparator.comparingInt(store -> TestDataOwner.position(store.store())))
                .toList();
    }

    private long erase(PersonDataContributor store, Map<String, PersonDataSelection> frozen, PersonScope person) {
        return Objects.requireNonNull(transactions.<Long>execute(
                status -> store.erase(Objects.requireNonNull(frozen.get(store.store())), person)));
    }

    private Checks.Held held(ReviewCheck check) {
        var held = transactions.<Map<UUID, Checks.Held>>execute(
                status -> holds.hold(check.getWorkspaceId(), List.of(check.getId())));
        return Objects.requireNonNull(Objects.requireNonNull(held).get(check.getId()));
    }

    private long count(String sql, Object argument) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, argument));
    }
}
