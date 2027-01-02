package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataErasureHold;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataScopeResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.PostgresPersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureNotice;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyOutcome;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Each step of an erasure commits with its receipt. After the last step, the erasure looks for rows of the person that a
 * write left since their step ran. It erases them in a new round, and stops for an administrator after the third round
 * that leaves some.
 */
class PersonDataRunnerIntegrationTest extends BaseIntegrationTest {
    private static final String COPY = "https://chat.example.test/copy/1";
    private static final String LATE_COPY = "https://chat.example.test/copy/2";

    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private IdentityRestrictionService suppression;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private AccountDeletion accountDeletion;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private IdentityRepository links;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    private TextErasure textErasure = mock(TextErasure.class);

    /** The steps in the order in which they ran, and where the erasure took the copy fence and gave it back. */
    private final List<String> events = new ArrayList<>();

    private TransactionTemplate tx;
    private long personId;
    private long userId;
    private long adminId;
    private long workspaceId;
    private @Nullable Runnable betweenRounds;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactions);
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".example.test"));
        userId = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(42L, "person", provider))
                .getId());
        var person = accounts.saveAndFlush(new Account("Person"));
        personId = Objects.requireNonNull(person.getId());
        var link = new Identity();
        link.setAccount(person);
        link.setServerId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey("42");
        links.saveAndFlush(link);
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        adminId = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }

    @Test
    void shouldKeepTheOriginalsWhenTheTextSearchFailsAndSearchAgainOnResume() {
        var source = new Step("original");
        source.rows.add(row("words"));
        textErasure = (requestId, person) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(person.accountId()).isEqualTo(personId);
            assertThat(source.rows).containsExactly(row("words"));
            events.add("search " + requestId);
            if (events.stream().filter(event -> event.startsWith("search ")).count() == 1)
                throw new IllegalStateException("Search failed");
        };
        var erasure = service(new SimpleMeterRegistry(), source);
        UUID id = admit(erasure);
        erasure.run(id);

        assertThat(events)
                .containsSubsequence("fence taken", "search " + id, "fence free")
                .doesNotContain("original");
        assertThat(source.rows).containsExactly(row("words"));
        assertStopped(id, "STORE_ERASURE_FAILED");
        events.add("resume");
        confirm(erasure, id);
        erasure.run(id);
        assertThat(events).containsSubsequence("resume", "fence taken", "search " + id, "original", "fence free");
        assertThat(source.rows).isEmpty();
    }

    /** A receipt without its erasure would keep the rows for ever, and an erasure without its receipt hides its count. */
    @Test
    void shouldKeepTheRowsOfAStepWhoseReceiptIsNotStored() {
        var emptying = new Step("emptying_step");
        emptying.afterFirstErase = () -> fixtureRows.update("UPDATE provider_user SET name=NULL WHERE id=?", userId);
        var failing = mock(PersonDataRequestRepository.class, delegatesTo(requests));
        doThrow(new TransientDataAccessResourceException("The database is away for a moment"))
                .when(failing)
                .saveAndFlush(argThat(request -> request.getCompletedJson().contains("emptying_step")));
        var erasure = service(failing, new SimpleMeterRegistry(), emptying);
        UUID id = admit(erasure);

        erasure.run(id);

        assertThat(events).contains("emptying_step");
        assertThat(holdsThePerson("provider_user")).isTrue();
        assertThat(PersonDataStoreReceipt.read(
                        mapper, requests.findById(id).orElseThrow().getCompletedJson()))
                .isEmpty();
    }

    /** These steps keep the row, so only what the row holds says whether something of the person is left. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "provider_user",
                "account",
                "passkey_protection_enabled",
                "passkey_recovery_required",
                "slack_thread"
            })
    void shouldEraseAKeptRowThatALaterWriteFilledAgain(String store) {
        workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("look-" + UUID.randomUUID()))
                .getId());
        var thread = WorkFixtures.supply(
                workspaceId,
                WorkFixtures.active(workspaceId, ThreadEvents.THREAD),
                ThreadEvents.THREAD,
                SlackThreadRemoval.place("T1", "C1", "1.0"),
                null);
        new SlackThreadTestSupport(fixtureRows, thread.connectionId()).seedChannel(workspaceId, "T1", "C1", "PENDING");
        fixtureRows.update("""
                INSERT INTO slack.thread (workspace_id, connection_id, item_id, slack_team_id, slack_channel_id, slack_thread_ts,
                    first_ts, last_ts, message_count, participant_account_ids)
                VALUES (?, ?, ?, 'T1', 'C1', '1.0', '1.0', '1.0', 0, ARRAY[?]::bigint[])
                """, workspaceId, thread.connectionId(), thread.itemId(), personId);
        var late = new Step("late_step");
        late.afterFirstErase = () -> {
            assertThat(holdsThePerson(store))
                    .as("the step of %s emptied its row", store)
                    .isFalse();
            fill(store);
            assertThat(holdsThePerson(store)).isTrue();
        };
        var erasure = service(
                new SimpleMeterRegistry(),
                Stream.concat(
                                TestDataOwner.contributors(catalogs).stream()
                                        .filter(real -> List.of("provider_user", "account", "slack_thread")
                                                .contains(real.store())),
                                Stream.of(late))
                        .toArray(PersonDataContributor[]::new));

        UUID id = admit(erasure);
        erasure.run(id);

        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState())
                .as("erasure failure: %s", request.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(holdsThePerson(store)).isFalse();
    }

    /**
     * Another round skips completed steps unless they are live or repeat their redaction. Between two
     * rounds, another person's erasure or a capture can take the copy fence.
     */
    @Test
    void shouldRepeatLiveStepsAndRedactCopiesAfterTheRowsThatWereLeft() {
        var early = new Step("early_step");
        var grown = new Step("grown_step");
        grown.rows.add(row("a"));
        var late = new Step("late_step");
        late.live = true;
        late.afterFirstErase = () -> grown.rows.add(row("b"));
        var copies = new Step("copy_step");
        copies.reapply = true;
        var erasure =
                service(new SimpleMeterRegistry(), new Step(SlackReplyDeletion.STORE), early, grown, late, copies);
        UUID id = admit(erasure);
        events.clear();

        erasure.run(id);

        assertThat(events)
                .containsExactly(
                        "fence taken",
                        SlackReplyDeletion.STORE,
                        "early_step",
                        "grown_step",
                        "late_step",
                        "copy_step",
                        "fence free",
                        "fence taken",
                        SlackReplyDeletion.STORE,
                        "grown_step",
                        "late_step",
                        "copy_step",
                        "fence free");
        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(Objects.requireNonNull(PersonDataStoreReceipt.read(mapper, request.getCompletedJson())
                                .get("grown_step"))
                        .count())
                .as("each row once")
                .isEqualTo(2);
    }

    @Test
    void shouldStopAfterThreeRoundsNameTheStoresAndStartAgainOnAResume() throws Exception {
        var endless = new Step("endless_step");
        endless.rows.addAll(List.of(row("private-key-1"), row("private-key-2")));
        endless.keepsRows = true;
        var meters = new SimpleMeterRegistry();
        var erasure = service(meters, endless);
        UUID id = admit(erasure);

        for (int resumes = 0; resumes < 2; resumes++) {
            events.clear();

            var failure =
                    LoggedEvents.during(PersonDataService.class, "person_data.erasure.failed", () -> erasure.run(id));

            assertThat(events).filteredOn("endless_step"::equals).hasSize(3);
            assertThat(failure)
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("person_data.left", "endless_step=2")
                            .allSatisfy((key, value) ->
                                    assertThat(String.valueOf(value)).doesNotContain("private-key")));
            assertThat(meters.counter("person.data.erasure.failures").count()).isEqualTo(resumes + 1);
            assertStopped(id, "STORE_ERASURE_FAILED");
            confirm(erasure, id);
        }

        endless.keepsRows = false;
        erasure.run(id);
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * The confirmation erases what is there then, not what the preview counted. An answer covers only the comments that
     * the preview showed: several comments can have the address of their work.
     */
    @ParameterizedTest
    @ValueSource(strings = {COPY, LATE_COPY})
    void shouldEraseWhatChangedSinceThePreviewAndAskAboutANewPlace(String laterPlace) {
        var comments = new Step("comment_step");
        comments.rows.add(copy("a"));
        var other = new Step("other_step");
        other.rows.add(row("gone"));
        var erasure = service(new SimpleMeterRegistry(), comments, other);
        UUID id = previewed(erasure);
        assertThat(requests.findById(id).orElseThrow().getSelectionsJson()).isNull();
        other.rows.clear();
        other.rows.addAll(List.of(row("new"), row("newer")));
        comments.rows.add(new PersonDataSelection.RowKey(Map.of("key", "b", "locator", laterPlace)));

        confirm(erasure, id);
        erasure.run(id);

        assertThat(comments.rows).isEmpty();
        assertThat(other.rows).isEmpty();
        assertThat(PersonDataStoreReceipt.read(
                        mapper, requests.findById(id).orElseThrow().getCompletedJson()))
                .hasEntrySatisfying(
                        "other_step", receipt -> assertThat(receipt.count()).isEqualTo(2));
        assertStopped(id, PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(erasure.get(id).late()).containsExactly(new ExternalDelivery(workspaceId, laterPlace));

        confirm(erasure, id);
        erasure.run(id);
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** The erasure goes on for a copy that a later round finds, and completes only with an answer for it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRequireANewDecisionForALaterCopyEvenAtTheSameLocator(boolean earlierCopy) {
        var copies = new Step("copy_step");
        if (earlierCopy) copies.rows.add(copy("a"));
        var late = new Step("late_step");
        late.afterFirstErase = () -> copies.rows.add(copy("b"));
        var erasure = service(new SimpleMeterRegistry(), copies, late);
        UUID id = admit(erasure);

        erasure.run(id);

        assertStopped(id, PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(copies.rows).isEmpty();
        assertThat(erasure.get(id).externalDeliveries())
                .extracting(ExternalDelivery::locator)
                .containsExactly(COPY);
        confirm(erasure, id);
        erasure.run(id);
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** The data goes at once. Only the end waits for the administrator, and only for the place that nobody confirmed. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseEverythingAndAskOnceAboutAPlaceThatAppearedDuringTheErasure(boolean afterTheStep) {
        var comments = new Step("comment_step");
        comments.latePlaces = true;
        comments.rows.add(copy("a"));
        var other = new Step("other_step");
        other.rows.add(row("other"));
        other.afterFirstErase =
                () -> comments.rows.add(new PersonDataSelection.RowKey(Map.of("key", "b", "locator", LATE_COPY)));
        var erasure = afterTheStep
                ? service(new SimpleMeterRegistry(), comments, other)
                : service(new SimpleMeterRegistry(), other, comments);
        UUID id = admit(erasure);

        erasure.run(id);

        assertThat(comments.rows).isEmpty();
        assertThat(other.rows).isEmpty();
        assertStopped(id, PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(erasure.get(id).late()).containsExactly(new ExternalDelivery(workspaceId, LATE_COPY));
        assertThatThrownBy(() -> tx.executeWithoutResult(_ -> erasure.requestErasure(id, adminId, false, false)))
                .as("nobody said what happened to the comment")
                .isInstanceOf(ResponseStatusException.class);

        confirm(erasure, id);
        erasure.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldLetAnotherPassFinishBetweenRounds() {
        var early = new Step("early_step");
        early.requiresCompleteSelection = true;
        var late = new Step("late_step");
        late.afterFirstErase = () -> early.rows.add(row("late"));
        var erasure = service(new SimpleMeterRegistry(), early, late);
        UUID id = admit(erasure);
        betweenRounds = () -> {
            var request = requests.findById(id).orElseThrow();
            assertThat(request.getSelectedAgainAt()).isNotNull();
            assertThat(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()))
                    .containsKeys("early_step", "late_step");
            confirm(erasure, id);
            erasure.run(id);
            var result = requests.findById(id).orElseThrow();
            assertThat(result.getState())
                    .as("failure: %s", result.getFailureCode())
                    .isEqualTo(PersonDataRequest.State.COMPLETE);
        };
        erasure.run(id);
        assertThat(early.rows).isEmpty();
        assertThat(events).filteredOn("early_step"::equals).hasSize(2);
    }

    @Test
    void shouldStopARecoveryForACopyFoundInAnotherRoundDespiteAnEarlierDecision() {
        var copies = new Step("copies");
        var late = new Step("late");
        late.afterFirstErase = () -> copies.rows.add(copy("b"));
        var erasure = service(new SimpleMeterRegistry(), copies, late);
        UUID id = admit(erasure);

        erasure.runRecovery(id, Set.of("a".repeat(64)));

        assertStopped(id, PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(erasure.get(id).externalDeliveries())
                .extracting(ExternalDelivery::locator)
                .containsExactly(COPY);
    }

    @Test
    void shouldDeleteALateSlackReplyAndCountEachReplyOnce(@Autowired AutowireCapableBeanFactory beans) {
        workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("replies-" + UUID.randomUUID()))
                .getId());
        var deleted = new ArrayList<String>();
        var deliveries = mock(SlackDeliveries.class);
        when(deliveries.forAccount(personId)).thenReturn(new SlackDeliveries.Status(false, List.of()));
        replyDeletions = (PersonDataReplyDeletions) beans.initializeBean(
                new PersonDataReplyDeletions(deliveries, new ErasureReplyRemovals() {
                    @Override
                    public Map<String, ErasureReplyOutcome> remove(
                            long workspace, List<String> locators, Instant since, Duration limit) {
                        locators.stream()
                                .filter(locator -> !deleted.contains(locator))
                                .forEach(deleted::add);
                        return locators.stream()
                                .collect(Collectors.toMap(Function.identity(), locator -> ErasureReplyOutcome.DELETED));
                    }

                    @Override
                    public boolean anyRunning(List<String> locators) {
                        return false;
                    }
                }),
                "lateSlackReplyDeletions");
        var replies = new Step(SlackReplyDeletion.STORE);
        var first =
                SlackReplyDeletion.locator("T1", "D1", "1.1", UUID.randomUUID().toString());
        var second =
                SlackReplyDeletion.locator("T1", "D1", "2.1", UUID.randomUUID().toString());
        replies.rows.add(reply(first));
        var source = new Step("source");
        var late = new Step("late");
        late.afterFirstErase = () -> {
            source.rows.add(reply(second));
            replies.rows.add(reply(second));
        };
        var erasure = service(new SimpleMeterRegistry(), replies, source, late);
        UUID id = admit(erasure);

        erasure.run(id);

        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(deleted).containsExactly(first, second);
        assertThat(Objects.requireNonNull(PersonDataStoreReceipt.read(mapper, request.getCompletedJson())
                                .get(SlackReplyDeletion.STORE))
                        .count())
                .isEqualTo(2);
    }

    private PersonDataSelection.RowKey reply(String locator) {
        return new PersonDataSelection.RowKey(Map.of("workspace_id", Long.toString(workspaceId), "locator", locator));
    }

    @Test
    void shouldRecomputeTheThreadOfALateMessageWithoutAnAccount() {
        var slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        String subject = "U" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        var identity = new PersonIdentity(Objects.requireNonNull(slack.getId()), subject, "T1");
        workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("thread-" + UUID.randomUUID()))
                .getId());
        var thread = WorkFixtures.supply(
                workspaceId,
                WorkFixtures.active(workspaceId, ThreadEvents.THREAD),
                ThreadEvents.THREAD,
                SlackThreadRemoval.place("T1", "C1", "1.0"),
                null);
        new SlackThreadTestSupport(fixtureRows, thread.connectionId()).seedChannel(workspaceId, "T1", "C1", "PENDING");
        fixtureRows.update("""
                INSERT INTO slack.thread(workspace_id, connection_id, item_id, slack_team_id, slack_channel_id, slack_thread_ts,
                    first_ts, last_ts, message_count, participant_account_ids)
                VALUES (?, ?, ?, 'T1', 'C1', '1.0', '1.0', '1.0', 1, '{}')
                """, workspaceId, thread.connectionId(), thread.itemId());
        insertMessage(subject, "1.0");
        var late = new Step("late");
        late.afterFirstErase = () -> {
            insertMessage(subject, "2.0");
            fixtureRows.update(
                    "UPDATE slack.thread SET message_count=1,first_ts='2.0',last_ts='2.0' WHERE workspace_id=? AND slack_team_id='T1' AND slack_channel_id='C1'",
                    workspaceId);
        };
        var erasure = service(
                new SimpleMeterRegistry(),
                Stream.concat(
                                TestDataOwner.contributors(catalogs).stream()
                                        .filter(store -> List.of("slack_message", "slack_thread")
                                                .contains(store.store())),
                                Stream.of(late))
                        .toArray(PersonDataContributor[]::new));
        UUID id = Objects.requireNonNull(tx.execute(status -> erasure.preview(adminId, null, List.of(identity))))
                .request()
                .getId();
        confirm(erasure, id);
        erasure.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(fixtureRows.queryForObject(
                        "SELECT message_count=0 AND first_ts IS NULL AND last_ts IS NULL FROM slack.thread WHERE workspace_id=? AND slack_team_id='T1' AND slack_channel_id='C1'",
                        Boolean.class,
                        workspaceId))
                .isTrue();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE workspace_id=? AND author_slack_user_id=?",
                        Long.class,
                        workspaceId,
                        subject))
                .isZero();
    }

    private void insertMessage(String subject, String ts) {
        fixtureRows.update(
                "INSERT INTO slack.message(workspace_id,connection_id,slack_team_id,slack_channel_id,slack_ts,slack_thread_ts,author_slack_user_id,text,ingested_at)"
                        + " SELECT workspace_id,connection_id,slack_team_id,slack_channel_id,?,'1.0',?,'text',now() FROM slack.channel WHERE workspace_id=? AND slack_channel_id='C1'",
                ts,
                subject,
                workspaceId);
    }

    private boolean holdsThePerson(String store) {
        return Boolean.TRUE.equals(
                switch (store) {
                    case "provider_user" ->
                        fixtureRows.queryForObject(
                                "SELECT name IS NOT NULL FROM provider_user WHERE id=?", Boolean.class, userId);
                    case "account", "passkey_protection_enabled", "passkey_recovery_required" ->
                        fixtureRows.queryForObject(
                                "SELECT time_zone IS NOT NULL OR passkey_protection_enabled OR passkey_recovery_required OR status<>'DELETED' FROM account WHERE id=?",
                                Boolean.class,
                                personId);
                    default ->
                        fixtureRows.queryForObject(
                                "SELECT ?=ANY(participant_account_ids) FROM slack.thread WHERE workspace_id=?",
                                Boolean.class,
                                personId,
                                workspaceId);
                });
    }

    private void fill(String store) {
        switch (store) {
            case "provider_user" -> {
                // The table's trigger refuses this write. Only the schema owner can write past it.
                var owner = PostgreSQLTestContainer.ownerJdbc();
                new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(owner.getDataSource())))
                        .executeWithoutResult(status -> {
                            String trigger = " TRIGGER trg_provider_user_keeps_erasure_tombstone";
                            owner.execute("ALTER TABLE public.provider_user DISABLE" + trigger);
                            owner.update("UPDATE public.provider_user SET name='Person' WHERE id=?", userId);
                            owner.execute("ALTER TABLE public.provider_user ENABLE ALWAYS" + trigger);
                        });
            }
            case "passkey_protection_enabled" ->
                fixtureRows.update(
                        "UPDATE account SET passkey_protection_enabled=true, version=version+1 WHERE id=?", personId);
            case "passkey_recovery_required" ->
                fixtureRows.update(
                        "UPDATE account SET passkey_recovery_required=true, version=version+1 WHERE id=?", personId);
            case "account" ->
                fixtureRows.update(
                        "UPDATE account SET time_zone='Europe/Berlin', version=version+1 WHERE id=?", personId);
            default ->
                fixtureRows.update(
                        "UPDATE slack.thread SET participant_account_ids=ARRAY[?]::bigint[] WHERE workspace_id=?",
                        personId,
                        workspaceId);
        }
    }

    private UUID admit(PersonDataService erasure) {
        UUID id = previewed(erasure);
        confirm(erasure, id);
        return id;
    }

    private UUID previewed(PersonDataService erasure) {
        return Objects.requireNonNull(tx.execute(status -> erasure.preview(adminId, personId, List.of())))
                .request()
                .getId();
    }

    /** Admits or resumes the request, with a confirmation of the copies that it lists. */
    private void confirm(PersonDataService erasure, UUID id) {
        tx.executeWithoutResult(status -> erasure.requestErasure(id, adminId, true, false));
    }

    private void assertStopped(UUID id, String failureCode) {
        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(request.getFailureCode()).isEqualTo(failureCode);
    }

    private static PersonDataSelection.RowKey row(String key) {
        return new PersonDataSelection.RowKey(Map.of("key", key));
    }

    private static PersonDataSelection.RowKey copy(String key) {
        return new PersonDataSelection.RowKey(Map.of("key", key, "locator", COPY));
    }

    private PersonDataService service(SimpleMeterRegistry meters, PersonDataContributor... stores) {
        return service(requests, meters, stores);
    }

    private PersonDataService service(
            PersonDataRequestRepository requests, SimpleMeterRegistry meters, PersonDataContributor... stores) {
        var fence = spy(new PostgresPersonDataCopyFence(Objects.requireNonNull(jdbc.getDataSource()), jdbc));
        doAnswer(call -> {
                    var lease = (PersonDataCopyFence.Lease) call.callRealMethod();
                    events.add("fence taken");
                    return new PersonDataCopyFence.Lease() {
                        @Override
                        public JdbcOperations jdbc() {
                            return lease.jdbc();
                        }

                        @Override
                        public void close() {
                            lease.close();
                            events.add("fence free");
                            var next = betweenRounds;
                            betweenRounds = null;
                            if (next != null) next.run();
                        }
                    };
                })
                .when(fence)
                .erase();
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, TestDataOwner.registry(), new AccountOwnerScope(jdbc)),
                TestDataOwner.registry(stores),
                requests,
                new PersonDataErasureHold(suppression, removals, fence, mock(AdministratorWorkspaceHold.class)),
                accountDeletion,
                transactions,
                mapper,
                jdbc,
                meters,
                mock(PrivacyJournal.class),
                mock(PrivacyJournalShipping.class),
                replyDeletions,
                textErasure,
                mock(ErasureNotice.class));
    }

    /** A step that deletes its rows, which the test keeps in memory. */
    private final class Step implements PersonDataCatalog.Store {
        private final String name;
        private final List<PersonDataSelection.RowKey> rows = new ArrayList<>();
        private @Nullable Runnable afterFirstErase;
        private boolean requiresCompleteSelection;
        private boolean keepsRows;
        private boolean live;
        private boolean latePlaces;
        private boolean reapply;

        @Override
        public boolean reapplyOnRetry() {
            return reapply;
        }

        @Override
        public boolean latePlaces() {
            return latePlaces;
        }

        Step(String name) {
            this.name = name;
        }

        @Override
        public String store() {
            return name;
        }

        /** The real store of the replies is live too: the step of a live store runs on every pass. */
        @Override
        public boolean selectionMustStayUnchanged() {
            return !live && !name.equals(SlackReplyDeletion.STORE);
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(rows);
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return List.of();
        }

        @Override
        public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
            if (requiresCompleteSelection && !selection.rows().containsAll(rows))
                throw new PersonDataSelectionIncomplete("A row appeared after selection");
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            events.add(name);
            var write = afterFirstErase;
            afterFirstErase = null;
            if (write != null) write.run();
            if (!keepsRows) rows.removeAll(selection.rows());
            return selection.rows().size();
        }

        @Override
        public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
            return selection.rows().stream()
                    .map(row -> row.columns().get("locator"))
                    .filter(Objects::nonNull)
                    .map(locator -> new ExternalDelivery(workspaceId, locator))
                    .distinct()
                    .toList();
        }
    }
}
