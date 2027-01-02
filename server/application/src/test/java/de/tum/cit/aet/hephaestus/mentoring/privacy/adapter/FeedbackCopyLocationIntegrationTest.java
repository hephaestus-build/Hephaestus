package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.mentoring.conversations.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackOfChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.FeedbackAfterReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * A comment on the work stays with its provider after Hephaestus deleted the feedback. The place of the comment stays
 * for each person whose erasure must ask for its removal, until that erasure, for one more retention period (#5584).
 */
class FeedbackCopyLocationIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private VerifiedAccountAbsorption absorption;

    private static final String QUOTED = "4242";
    private static final String STRANGER = "4343";
    private static final String COMMENT = "https://copied-places.example/group/project/-/merge_requests/7#note_11";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PracticesPersonDataCatalog practices;

    @Autowired
    private FeedbackErasure lineages;

    @Autowired
    private FeedbackCopyLocations locations;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private CheckRetentionService retention;

    @Autowired
    private FeedbackOfChecks feedbackOfChecks;

    @Autowired
    private Retention history;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private IdentityProvider provider;
    private ReviewIntegrationData.Scenario scenario;
    private ReviewCheck check;
    private long developer;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://copied-places.example"));
        scenario = data.scenario();
        check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        developer = Objects.requireNonNull(check.getAboutAccountId());
    }

    @Test
    void shouldKeepThePlaceForTheDeveloperAndForEachQuotedPersonWhenRetentionDeletesTheFeedback() {
        commented(deliveredLongAgo(QUOTED), COMMENT);

        long ws = check.getWorkspaceId();
        var review = check.getReviewId();
        owner.update(
                "INSERT INTO review_feedback(id, workspace_id, review_id, audience, state) VALUES (?, ?, ?, 'WORK', 'FEEDBACK')",
                UUID.randomUUID(),
                ws,
                review);
        assertThat(Objects.requireNonNull(feedbackOfChecks
                                .afterReviews(ws, List.of(review), false)
                                .get(review))
                        .work())
                .isEqualTo(Outcome.FEEDBACK);

        retention.purgeWorkspace(ws, cutoff());

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM comment_placement WHERE workspace_id=?",
                        Long.class,
                        check.getWorkspaceId()))
                .isZero();
        assertThat(Objects.requireNonNull(feedbackOfChecks
                                .afterReviews(ws, List.of(review), false)
                                .get(review))
                        .work())
                .isEqualTo(Outcome.NO_FEEDBACK);
        var place = new ExternalDelivery(check.getWorkspaceId(), COMMENT);
        assertThat(listed(developer())).containsExactly(place);
        assertThat(listed(quoted(QUOTED))).containsExactly(place);
        assertThat(listed(quoted(STRANGER))).isEmpty();
        assertThat(owner.queryForList("SELECT to_jsonb(l)::text FROM feedback_copy_location l", String.class))
                .as("a place holds no text of the feedback")
                .hasSize(2)
                .noneMatch(row -> row.contains("Keep the cause."));
    }

    /** An edit that no read proved is in the comment that it names. A read that proved it absent left that comment. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheCommentThatAnEditNamesUnlessTheEditIsProvedAbsent(boolean absent) {
        UUID feedback = deliveredLongAgo(QUOTED);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,readback,edited_ref,edited_url) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'FAILED',CAST(? AS timestamptz),?,'note_11',?)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,readback,edited_ref,edited_url)
                SELECT id,workspace_id,feedback_id,'PRESENT','NOTHING',
                       state,write_started_at,readback,edited_ref,edited_url FROM sample JOIN stored USING(id)
                """,
                        UUID.randomUUID(),
                        check.getWorkspaceId(),
                        feedback,
                        Timestamp.from(cutoff().minus(Duration.ofDays(1))),
                        absent ? "ABSENT" : null,
                        COMMENT);

        retention.purgeWorkspace(check.getWorkspaceId(), cutoff());

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM comment_placement WHERE workspace_id=?",
                        Long.class,
                        check.getWorkspaceId()))
                .isZero();
        assertThat(places()).isEqualTo(absent ? 0 : 2);
    }

    @UnboundEntryPoint
    @Test
    void shouldEndAPlaceAfterOneMoreRetentionPeriod() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        fixtureSql.asCaller(retention).purgeWorkspace(check.getWorkspaceId(), cutoff());

        recordedAt(period().minusDays(1));
        assertThat(fixtureSql.asCaller(lineages).workspacesWithExpired(cutoff()))
                .doesNotContain(check.getWorkspaceId());
        ScheduledLocks.free(jdbc, CheckRetentionService.class, "purge");
        retention.purge();
        assertThat(places()).isEqualTo(2);

        recordedAt(period().plusDays(1));
        assertThat(fixtureSql.asCaller(lineages).workspacesWithExpired(cutoff()))
                .contains(check.getWorkspaceId());
        ScheduledLocks.free(jdbc, CheckRetentionService.class, "purge");
        retention.purge();
        assertThat(places()).isZero();
    }

    /** The expiry deletes no place before 15 days, the shortest retention that a server accepts. */
    @Test
    void shouldKeepAPlaceForFifteenDaysWhateverCutoffTheApplicationGives() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(check.getWorkspaceId(), cutoff());

        recordedAt(Duration.ofHours(359));
        for (String cutoff : List.of("infinity", "now"))
            assertThat(expireUntil(cutoff)).isZero();
        assertThat(places()).isEqualTo(2);

        recordedAt(Duration.ofHours(361));
        assertThat(expireUntil("now")).isEqualTo(2);
        assertThat(places()).isZero();
    }

    /** The erasure of a quoted person deletes feedback of a colleague. The colleague's own erasure still lists it. */
    @Test
    void shouldKeepThePlaceForTheDeveloperWhenAnotherPersonsErasureDeletesTheFeedback() {
        commented(deliveredLongAgo(QUOTED, STRANGER), COMMENT);

        erase(quoted(QUOTED));

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM comment_placement WHERE workspace_id=?",
                        Long.class,
                        check.getWorkspaceId()))
                .isZero();
        assertThat(listed(quoted(QUOTED))).isEmpty();
        assertThat(listed(developer())).extracting(ExternalDelivery::locator).containsExactly(COMMENT);
        assertThat(listed(quoted(STRANGER)))
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
    }

    /** Nobody could check whether the comment is on the work, so the others whom it can quote must look there too. */
    @Test
    void shouldKeepTheWorkOfACopyForTheOthersWhenItsCheckGotNoAnswer(
            @Autowired ReviewLookupData lookup, @Autowired ItemRepository items) {
        var work = lookup.work(scenario.workspace(), IdentityProviderType.GITLAB, true);
        String url = lookup.url(work);
        var pull = WorkFixtures.item(items, work).orElseThrow();
        check = data.check(
                new ReviewIntegrationData.Scenario(scenario.workspace(), scenario.account(), scenario.practice(), pull),
                CheckOutcome.NOT_MET,
                Instant.now());
        UUID feedback = deliveredLongAgo(QUOTED);
        UUID copy = writeStarted(feedback);
        checkedWithoutAnswer(feedback);

        erase(quoted(QUOTED));

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM comment_placement WHERE workspace_id=?",
                        Long.class,
                        check.getWorkspaceId()))
                .isZero();
        assertThat(listed(quoted(QUOTED))).isEmpty();
        assertThat(listed(developer()))
                .extracting(ExternalDelivery::locator)
                .containsExactly("feedback-copy:" + copy + "?on=" + url);
    }

    /** As when a check starts after the preparation of the erasure: it can still find the comment. */
    @Test
    void shouldNotDeleteACopyWhoseWriteIsUnresolved() {
        UUID copy = writeStarted(deliveredLongAgo(QUOTED));

        assertThatThrownBy(() -> erase(quoted(QUOTED))).isInstanceOf(PersonDataCopyUnresolved.class);

        assertThat(count("SELECT count(*) FROM feedback")).isOne();
        assertThat(fixtureRows.queryForList("SELECT id FROM feedback_copy", UUID.class))
                .containsExactly(copy);
    }

    @Test
    void shouldDeleteOnlyThePlaceOfThePersonWhoseErasureEnds() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(check.getWorkspaceId(), cutoff());

        assertThat(erase(quoted(QUOTED)).get("feedback_copy_location")).isOne();

        assertThat(listed(quoted(QUOTED))).isEmpty();
        assertThat(listed(developer())).hasSize(1);
    }

    /** Retention deleted the feedback after the erasure was admitted, so nobody was asked to remove the comment. */
    @Test
    void shouldStopAnErasureThatNeverListedThePlace() {
        var person = quoted(QUOTED);
        var admitted = asPerson(person, () -> select(person));
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(check.getWorkspaceId(), cutoff());

        assertThatThrownBy(() -> eraseInOrder(admitted, person)).isInstanceOf(PersonDataSelectionIncomplete.class);

        assertThat(listed(person))
                .as("the Resume lists it")
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
        erase(person);
        assertThat(listed(person)).isEmpty();
        assertThat(eraseInOrder(admitted, person).get("feedback_copy_location"))
                .as("an erasure that listed no place goes on when there is none")
                .isZero();
    }

    /** The selection listed the copy while the feedback existed. No list of the places shows it since. */
    @Test
    void shouldStopAnErasureWhoseSelectedCopyRetentionDeletedSince() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        var person = quoted(QUOTED);
        var admitted = asPerson(person, () -> select(person));
        retention.purgeWorkspace(check.getWorkspaceId(), cutoff());

        assertThatThrownBy(() -> eraseInOrder(admitted, person)).isInstanceOf(PersonDataSelectionIncomplete.class);

        assertThat(listed(person))
                .as("the Resume lists it")
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
    }

    @Test
    void shouldGiveThePlaceInAnExportOnlyToThePersonWhoGotTheFeedback() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(check.getWorkspaceId(), cutoff());
        var selected = asPerson(developer(), () -> store().select(developer()));

        assertThat(exported(developer()))
                .singleElement()
                .satisfies(row -> assertThat(row.path("locator").asString()).isEqualTo(COMMENT));
        assertThat(exported(quoted(QUOTED)))
                .as("the comment is on a colleague's work, so the export only names it")
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        assertThat(asPerson(quoted(STRANGER), () -> PersonDataBundles.records(store(), selected, quoted(STRANGER))))
                .as("a frozen key gives no access")
                .isEmpty();
    }

    @Test
    void shouldKeepAnswerLocationsThroughAbsorptionAndRemoveOnlyThoseOfTheBoundAccount() {
        var identity = developerIsUnclaimed();
        long claiming = anotherAccount();
        long workspace = check.getWorkspaceId();
        var question = UUID.randomUUID();
        var receipt = new ExternalDelivery(workspace, "slack:T1/D1/101.1?question=" + question);
        var possible = new ExternalDelivery(workspace, "slack:T1/D1?after=100.1&answers=1");
        transactions.executeWithoutResult(_ -> {
            locations.keepSlackAnswer(workspace, developer, question, receipt.locator());
            locations.keepSlackAnswer(workspace, developer, question, receipt.locator());
            locations.keepSlackAnswer(workspace, developer, question, possible.locator());
        });
        assertThat(listed(account(claiming))).isEmpty();
        assertThat(listed(developer())).containsExactlyInAnyOrder(receipt, possible);
        absorption.absorbUnclaimed(verifiedClaim(claiming, developer, identity));
        var person = account(claiming);
        assertThat(listed(person)).containsExactlyInAnyOrder(receipt, possible);
        assertThat(exported(person))
                .allSatisfy(
                        row -> assertThat(row.path("question_id").asString()).isEqualTo(question.toString()))
                .extracting(row -> row.path("locator").asString())
                .containsExactlyInAnyOrder(receipt.locator(), possible.locator());
        asPerson(person, () -> store().erase(store().select(person), person));
        assertThat(listed(person)).isEmpty();
    }

    @Test
    void shouldKeepBothPlacesForTheQuotedPersonAfterDeletingASettledCopy() {
        var feedback = deliveredLongAgo(QUOTED);
        var copy = UUID.randomUUID();
        long workspace = check.getWorkspaceId();
        var receipt = new ExternalDelivery(workspace, "slack:T1/D1/101.1?question=" + UUID.randomUUID());
        var earlier = new ExternalDelivery(workspace, "slack:T1/D1?after=100.1&answers=1");
        owner.update("""
                INSERT INTO feedback_copy(id, workspace_id, feedback_id, kind, position, chat_state, chat_write_started_at,
                    chat_last_error, chat_locator, chat_earlier)
                VALUES (?,?,?,'CHAT_TURN',0,'WRITE_STARTED',now(),'Unconfirmed',?,?)
                """, copy, workspace, feedback, receipt.locator(), earlier.locator());
        var person = quoted(QUOTED);
        assertThat(asPerson(person, () -> copies().externalDeliveries(copies().select(person))))
                .containsExactlyInAnyOrder(receipt, earlier);
        assertThat(locations.of(workspace + 1, List.of(copy))).isEmpty();
        retention.purgeWorkspace(workspace, cutoff());
        assertThat(listed(person)).containsExactlyInAnyOrder(receipt, earlier);
        assertThat(exported(person)).hasSize(2).noneMatch(row -> row.has("locator"));
        assertThat(listed(quoted(STRANGER))).isEmpty();
    }

    /** A colleague's answer can show the person's feedback, and its place names the colleague's DM. */
    @Test
    void shouldHideSlackLocationsOfDeletedFeedbackInAnExport() {
        owner.update(
                "INSERT INTO feedback_copy_location(workspace_id,copy_id,locator,recorded_at,person_account_id)"
                        + " VALUES(?,?,?,now(),?)",
                check.getWorkspaceId(),
                UUID.randomUUID(),
                "slack:T1/D0COLLEAGUE/1700000000.000100?question=" + UUID.randomUUID(),
                developer);

        assertThat(listed(developer())).hasSize(1);
        assertThat(exported(developer()))
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
    }

    /** A disconnect, a channel erasure and each other source withdrawal delete feedback through its checks. */
    @Test
    void shouldKeepThePlaceWhenASourceErasureDeletesTheFeedback() {
        commented(deliveredLongAgo(QUOTED), COMMENT);

        OrganizationJobs.workspace(check.getWorkspaceId())
                .run(() -> transactions.executeWithoutResult(status -> lineages.eraseBasedOn(
                        check.getWorkspaceId(),
                        List.of(check.getId()),
                        new FeedbackErasure.Sighted(List.of(), List.of()),
                        CheckErasureCause.WITHDRAWAL)));

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM comment_placement WHERE workspace_id=?",
                        Long.class,
                        check.getWorkspaceId()))
                .isZero();
        assertThat(listed(developer())).extracting(ExternalDelivery::locator).containsExactly(COMMENT);
        assertThat(listed(quoted(QUOTED))).extracting(ExternalDelivery::locator).containsExactly(COMMENT);
    }

    @Test
    void shouldMoveThePlacesOfAnUnclaimedAccountToThePersonWhoClaimsIt() {
        var identity = developerIsUnclaimed();
        commented(deliveredLongAgo(), COMMENT);
        retention.purgeWorkspace(check.getWorkspaceId(), cutoff());
        long claiming = anotherAccount();

        absorption.absorbUnclaimed(verifiedClaim(claiming, developer, identity));

        assertThat(listed(account(claiming)))
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
    }

    /** The claim deletes the unclaimed account, so a place that it does not see would go with the account. */
    @Test
    void shouldGiveThePlaceToTheClaimingAccountWhenTheClaimMeetsAnotherPersonsErasure() throws Exception {
        var identity = developerIsUnclaimed();
        commented(deliveredLongAgo(QUOTED), COMMENT);
        long claiming = anotherAccount();
        var person = quoted(QUOTED);
        var selected = asPerson(person, () -> copies().select(person));

        var erasure = HeldTransaction.holdIn(transactions, jdbc, () -> copies().erase(selected, person));
        var claim = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> absorption.absorbUnclaimed(verifiedClaim(claiming, developer, identity))));
        erasure.commitAfter(
                claim,
                () -> assertThat(erasure.blockedStatements())
                        .as("the claim waits for the feedback")
                        .anySatisfy(statement -> assertThat(statement).containsIgnoringCase("update feedback ")));
        claim.get(30, TimeUnit.SECONDS);

        assertThat(listed(account(claiming)))
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
    }

    @Test
    void shouldGiveThePlaceToTheClaimingAccountWhenAnotherPersonsErasureMeetsTheClaim() throws Exception {
        var identity = developerIsUnclaimed();
        commented(deliveredLongAgo(QUOTED), COMMENT);
        long claiming = anotherAccount();
        var person = quoted(QUOTED);
        var selected = asPerson(person, () -> copies().select(person));

        var claim = HeldTransaction.holdIn(
                transactions, jdbc, () -> absorption.absorbUnclaimed(verifiedClaim(claiming, developer, identity)));
        var erasure = CompletableFuture.runAsync(() -> asPerson(person, () -> copies().erase(selected, person)));
        claim.commitAfter(erasure);
        erasure.get(30, TimeUnit.SECONDS);

        assertThat(listed(account(claiming)))
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
    }

    /** The function cannot read the constant, so this pins the two texts to each other. */
    @Test
    void shouldCompareACopiedIdentityAsEveryOtherStoreDoes() {
        assertThat(fixtureRows.queryForObject(
                        "SELECT prosrc FROM pg_proc WHERE oid='public.person_feedback_copy_locations(jsonb)'::regprocedure",
                        String.class))
                .contains(CopiedIdentityMatch.PERSON);
    }

    private PersonDataContributor store() {
        return store("feedback_copy_location");
    }

    private PersonDataContributor copies() {
        return store("feedback_copy");
    }

    private PersonDataContributor store(String name) {
        return personDataSteps.of(practices).stream()
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private List<JsonNode> exported(PersonScope person) {
        return asPerson(person, () -> PersonDataBundles.records(store(), store().select(person), person));
    }

    /** From here the check and the feedback are about a member whom only a sync knows. */
    private PersonIdentity developerIsUnclaimed() {
        var identity = new PersonIdentity(Objects.requireNonNull(provider.getId()), "5151", null);
        developer = people.ensureHuman(identity, "Unclaimed developer").requireAccountId();
        fixtureRows.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')",
                check.getWorkspaceId(),
                developer);
        owner.update("UPDATE review_check SET about_account_id=? WHERE id=?", developer, check.getId());
        return identity;
    }

    private long anotherAccount() {
        return Objects.requireNonNull(
                data.check(data.scenario(), CheckOutcome.NOT_MET, Instant.now()).getAboutAccountId());
    }

    private List<ExternalDelivery> listed(PersonScope person) {
        return asPerson(person, () -> store().externalDeliveries(store().select(person)));
    }

    private Map<String, Long> erase(PersonScope person) {
        return eraseInOrder(asPerson(person, () -> select(person)), person);
    }

    private Map<String, PersonDataSelection> select(PersonScope person) {
        return personDataSteps.of(practices).stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(person)));
    }

    private Map<String, Long> eraseInOrder(Map<String, PersonDataSelection> frozen, PersonScope person) {
        var erased = new HashMap<String, Long>();
        personDataSteps.of(practices).stream()
                .sorted(Comparator.comparingInt(store -> TestDataOwner.position(store.store())))
                .forEach(store -> erased.put(
                        store.store(),
                        asPerson(
                                person, () -> store.erase(Objects.requireNonNull(frozen.get(store.store())), person))));
        return erased;
    }

    /** Each step of a request runs in a transaction that binds the person's account, if they have one. */
    private <T> T asPerson(PersonScope person, Supplier<T> step) {
        return personDataSteps.asStepOf(person, step);
    }

    private PersonScope developer() {
        return account(developer);
    }

    private static PersonScope account(long account) {
        return new PersonScope(account, List.of(), List.of());
    }

    private PersonScope quoted(String subject) {
        return new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), subject, null)), List.of());
    }

    private Instant cutoff() {
        return history.historyCutoff(Instant.now());
    }

    private Duration period() {
        return Duration.between(cutoff(), Instant.now());
    }

    /** Feedback that cites the check, for its developer and past the retention. Its review item names these people. */
    private UUID deliveredLongAgo(String... quoted) {
        UUID id = UUID.randomUUID();
        var delivered = Timestamp.from(cutoff().minus(Duration.ofDays(1)));
        fixtureRows.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at,delivered_at)"
                        + " VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED','Keep the cause.',?,?)",
                id,
                check.getWorkspaceId(),
                check.getReviewId(),
                check.getItemId(),
                check.getItemId(),
                check.getWorkspaceId(),
                developer,
                delivered,
                delivered);
        fixtureRows.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                check.getWorkspaceId(),
                id,
                check.getId(),
                developer);
        for (String subject : quoted)
            fixtureRows.update(
                    "INSERT INTO review_item_copied_identity(workspace_id,review_id,practice_id,item_id,provider_type,server_id,subject)"
                            + " VALUES(?,?,?,?,'GITLAB',?,?)",
                    check.getWorkspaceId(),
                    check.getReviewId(),
                    check.getPracticeId(),
                    check.getItemId(),
                    provider.getId(),
                    subject);
        return id;
    }

    private void commented(UUID feedback, String url) {
        UUID copy = UUID.randomUUID();
        var posted = Timestamp.from(cutoff().minus(Duration.ofDays(1)));
        PostgreSQLTestContainer.ownerJdbc().update("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,posted_at,external_url) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'POSTED',CAST(? AS timestamptz),CAST(? AS timestamptz),?)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,posted_at,external_url)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_started_at,posted_at,external_url FROM sample JOIN stored USING(id)
                """, copy, check.getWorkspaceId(), feedback, posted, posted, url);
    }

    private UUID writeStarted(UUID feedback) {
        UUID copy = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'WRITE_STARTED',CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','UNKNOWN',
                       state,write_started_at FROM sample JOIN stored USING(id)
                """,
                        copy,
                        check.getWorkspaceId(),
                        feedback,
                        Timestamp.from(cutoff().minus(Duration.ofDays(1))));
        return copy;
    }

    /** The ended readback of a copy that the provider did not answer. */
    private void checkedWithoutAnswer(UUID feedback) {
        fixtureRows.update("""
                INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state,
                  stop_reason, subject_account_id, attempts, max_attempts, next_attempt_at, ended_at, created_at, updated_at, wanted, seen)
                VALUES (gen_random_uuid(), ?, 'WORK_COMMENT', 'POST', 'feedback:' || ?, 'feedback:' || ? || ':' || gen_random_uuid() || ':POST',
                  'v0:' || gen_random_uuid(), 'UNCERTAIN', 'WRITE_UNCONFIRMED', ?, 8, 8, now(), now(), now(), now(), 'PRESENT', 'UNKNOWN')
                """, check.getWorkspaceId(), feedback.toString(), feedback.toString(), developer);
    }

    private long expireUntil(String cutoff) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT public.delete_feedback_copy_locations(?, CAST(? AS timestamptz))",
                Long.class,
                check.getWorkspaceId(),
                cutoff));
    }

    private void recordedAt(Duration ago) {
        owner.update(
                "UPDATE feedback_copy_location SET recorded_at=?",
                Timestamp.from(Instant.now().minus(ago)));
    }

    private long places() {
        return Objects.requireNonNull(owner.queryForObject("SELECT count(*) FROM feedback_copy_location", Long.class));
    }

    private long count(String sql) {
        return Objects.requireNonNull(fixtureRows.queryForObject(sql, Long.class));
    }
}
