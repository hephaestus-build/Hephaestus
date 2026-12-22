package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A comment on the work stays with its provider after Hephaestus deleted the feedback. The place of the comment stays
 * for each person whose erasure must ask for its removal, until that erasure, for one more retention period (#5584).
 */
class FeedbackCopyLocationIntegrationTest extends BaseIntegrationTest {
    private static final String QUOTED = "4242";
    private static final String STRANGER = "4343";
    private static final String COMMENT = "https://copied-places.example/group/project/-/merge_requests/7#note_11";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PracticesPersonDataCatalog practices;

    @Autowired
    private FeedbackErasure lineages;

    @Autowired
    private FeedbackAccountAbsorptionContributor absorption;

    @Autowired
    private ResultRetentionService retention;

    @Autowired
    private FeedbackRetentionProperties properties;

    @Autowired
    private OwnerScope owners;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private IdentityProvider provider;
    private Result result;
    private long developer;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://copied-places.example"));
        result = data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());
        developer = Objects.requireNonNull(result.getDeveloperId());
    }

    @Test
    void shouldKeepThePlaceForTheDeveloperAndForEachQuotedPersonWhenRetentionDeletesTheFeedback() {
        commented(deliveredLongAgo(QUOTED), COMMENT);

        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        var place = new ExternalDelivery(result.getWorkspaceId(), COMMENT);
        assertThat(listed(developer())).containsExactly(place);
        assertThat(listed(quoted(QUOTED))).containsExactly(place);
        assertThat(listed(quoted(STRANGER))).isEmpty();
        assertThat(owner.queryForList("SELECT to_jsonb(l)::text FROM feedback_copy_location l", String.class))
                .as("a place holds no text of the feedback")
                .hasSize(2)
                .noneMatch(row -> row.contains("Keep the cause."));
    }

    @Test
    void shouldKeepNoPlaceForACopyThatIsNotOutsideHephaestus() {
        UUID feedback = deliveredLongAgo(QUOTED);
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_started_at,readback)"
                        + " VALUES(?,?,?,'SUMMARY',0,'FAILED',?,'ABSENT')",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                feedback,
                Timestamp.from(cutoff().minus(Duration.ofDays(1))));

        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        assertThat(places()).isZero();
    }

    @Test
    void shouldEndAPlaceAfterOneMoreRetentionPeriod() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());

        recordedAt(properties.feedbackRetention().minusDays(1));
        assertThat(lineages.workspacesWithExpired(cutoff())).doesNotContain(result.getWorkspaceId());
        ScheduledLocks.free(jdbc, ResultRetentionService.class, "purge");
        retention.purge();
        assertThat(places()).isEqualTo(2);

        recordedAt(properties.feedbackRetention().plusDays(1));
        assertThat(lineages.workspacesWithExpired(cutoff())).contains(result.getWorkspaceId());
        ScheduledLocks.free(jdbc, ResultRetentionService.class, "purge");
        retention.purge();
        assertThat(places()).isZero();
    }

    /** The erasure of a quoted person deletes feedback of a colleague. The colleague's own erasure still lists it. */
    @Test
    void shouldKeepThePlaceForTheDeveloperWhenAnotherPersonsErasureDeletesTheFeedback() {
        commented(deliveredLongAgo(QUOTED, STRANGER), COMMENT);

        erase(quoted(QUOTED));

        assertThat(count("SELECT count(*) FROM feedback")).isZero();
        assertThat(listed(quoted(QUOTED))).isEmpty();
        assertThat(listed(developer())).extracting(ExternalDelivery::locator).containsExactly(COMMENT);
        assertThat(listed(quoted(STRANGER)))
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
    }

    @Test
    void shouldDeleteOnlyThePlaceOfThePersonWhoseErasureEnds() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());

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
        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());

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

    @Test
    void shouldGiveAPersonOnlyTheirOwnPlacesInAnExport() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());
        var selected = asPerson(developer(), () -> store().select(developer()));

        assertThat(asPerson(developer(), () -> store().export(selected, developer())))
                .singleElement()
                .satisfies(row -> assertThat(row.path("locator").asString()).isEqualTo(COMMENT));
        assertThat(asPerson(quoted(STRANGER), () -> store().export(selected, quoted(STRANGER))))
                .as("a frozen key gives no access")
                .isEmpty();
    }

    @Test
    void shouldDeleteThePlacesWithTheirWorkspaceOnly() {
        commented(deliveredLongAgo(QUOTED), COMMENT);
        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());
        var other = data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());

        transactions.executeWithoutResult(status -> lineages.deleteWorkspaceFeedback(other.getWorkspaceId()));
        assertThat(places()).isEqualTo(2);

        transactions.executeWithoutResult(status -> lineages.deleteWorkspaceFeedback(result.getWorkspaceId()));
        assertThat(places()).isZero();
    }

    @Test
    void shouldMoveThePlacesOfAnUnclaimedAccountToThePersonWhoClaimsIt() {
        commented(deliveredLongAgo(), COMMENT);
        retention.purgeWorkspace(result.getWorkspaceId(), cutoff());
        long claiming = Objects.requireNonNull(data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now())
                .getDeveloperId());

        transactions.executeWithoutResult(status -> absorption.absorb(claiming, developer));
        assertThat(listed(account(claiming)))
                .as("an active account is not absorbed")
                .isEmpty();

        jdbc.update("UPDATE account SET status='UNCLAIMED' WHERE id=?", developer);
        transactions.executeWithoutResult(status -> absorption.absorb(claiming, developer));
        assertThat(listed(account(claiming)))
                .extracting(ExternalDelivery::locator)
                .containsExactly(COMMENT);
    }

    /** The function cannot read the constant, so this pins the two texts to each other. */
    @Test
    void shouldCompareACopiedIdentityAsEveryOtherStoreDoes() {
        assertThat(jdbc.queryForObject(
                        "SELECT prosrc FROM pg_proc WHERE oid='public.person_feedback_copy_locations(jsonb)'::regprocedure",
                        String.class))
                .contains(CopiedIdentityMatch.PERSON);
    }

    private PersonDataContributor store() {
        return practices.contributors().stream()
                .filter(store -> store.store().equals("feedback_copy_location"))
                .findFirst()
                .orElseThrow();
    }

    private List<ExternalDelivery> listed(PersonScope person) {
        return asPerson(person, () -> store().externalDeliveries(store().select(person)));
    }

    private Map<String, Long> erase(PersonScope person) {
        return eraseInOrder(asPerson(person, () -> select(person)), person);
    }

    private Map<String, PersonDataSelection> select(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(person)));
    }

    private Map<String, Long> eraseInOrder(Map<String, PersonDataSelection> frozen, PersonScope person) {
        var erased = new HashMap<String, Long>();
        practices.contributors().stream()
                .sorted(Comparator.comparingInt(PersonDataContributor::getOrder))
                .forEach(store -> erased.put(
                        store.store(),
                        asPerson(
                                person, () -> store.erase(Objects.requireNonNull(frozen.get(store.store())), person))));
        return erased;
    }

    /** Each step of a request runs in a transaction that binds the person's account, if they have one. */
    private <T> T asPerson(PersonScope person, Supplier<T> step) {
        return Objects.requireNonNull(transactions.execute(status -> {
            if (person.accountId() != null) owners.ofJob(person.accountId());
            return step.get();
        }));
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
        return Instant.now().minus(properties.feedbackRetention());
    }

    /** Feedback for the result's developer past the retention, whose complete copy record names these people. */
    private UUID deliveredLongAgo(String... quoted) {
        UUID id = UUID.randomUUID();
        var delivered = Timestamp.from(cutoff().minus(Duration.ofDays(1)));
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,"
                        + "created_at,delivered_at,copied_identities_recorded)"
                        + " VALUES(?,?,?,?,?,'ON_WORK','DELIVERED','Keep the cause.',?,?,true)",
                id,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                developer,
                delivered,
                delivered);
        for (String subject : quoted)
            jdbc.update(
                    "INSERT INTO feedback_copied_identity(workspace_id,feedback_id,provider_type,provider_origin,subject)"
                            + " VALUES(?,?,'GITLAB',?,?)",
                    result.getWorkspaceId(),
                    id,
                    provider.getServerUrl(),
                    subject);
        return id;
    }

    private void commented(UUID feedback, String url) {
        UUID copy = UUID.randomUUID();
        var posted = Timestamp.from(cutoff().minus(Duration.ofDays(1)));
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_started_at,posted_at,"
                        + "external_url) VALUES(?,?,?,'SUMMARY',0,'POSTED',?,?,?)",
                copy,
                result.getWorkspaceId(),
                feedback,
                posted,
                posted,
                url);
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
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
