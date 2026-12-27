package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Each step of an erasure commits with its receipt. After the last step, the erasure looks for rows of the person that a
 * write left since their step ran. It erases them in a new round, and stops for an administrator after the third round
 * that leaves some.
 */
class PersonDataRunnerIntegrationTest extends BaseIntegrationTest {
    private static final String COPY = "https://chat.example.test/copy/1";

    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private JdbcTemplate jdbc;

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
    private UserRepository users;

    @Autowired
    private IdentityRepository links;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    /** The steps in the order in which they ran, and where the erasure took the copy fence and gave it back. */
    private final List<String> events = new ArrayList<>();

    private TransactionTemplate tx;
    private long personId;
    private long userId;
    private long adminId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        tx = new TransactionTemplate(transactions);
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://look.example.test"));
        userId = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(42L, "person", provider))
                .getId());
        var person = accounts.saveAndFlush(new Account("Person"));
        personId = Objects.requireNonNull(person.getId());
        var link = new Identity();
        link.setAccount(person);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey("42");
        links.saveAndFlush(link);
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        adminId = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }

    /** A receipt without its erasure would keep the rows for ever, and an erasure without its receipt hides its count. */
    @Test
    void shouldKeepTheRowsOfAStepWhoseReceiptIsNotStored() {
        var emptying = new Step("emptying_step");
        emptying.afterFirstErase = () -> jdbc.update("UPDATE \"user\" SET name=NULL WHERE id=?", userId);
        var failing = mock(PersonDataRequestRepository.class, delegatesTo(requests));
        doThrow(new TransientDataAccessResourceException("The database is away for a moment"))
                .when(failing)
                .saveAndFlush(argThat(request -> request.getCompletedJson().contains("emptying_step")));
        var erasure = service(failing, new SimpleMeterRegistry(), emptying);
        UUID id = admit(erasure);

        erasure.run(id);

        assertThat(holdsThePerson("user")).isTrue();
        assertThat(PersonDataStoreReceipt.read(
                        mapper, requests.findById(id).orElseThrow().getCompletedJson()))
                .isEmpty();
    }

    /** These steps keep the row, so only what the row holds says whether something of the person is left. */
    @ParameterizedTest
    @ValueSource(strings = {"user", "account", "slack_thread"})
    void shouldEraseAKeptRowThatALaterWriteFilledAgain(String store) {
        long workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second-look"))
                .getId());
        jdbc.update(
                "INSERT INTO slack_thread (workspace_id, slack_channel_id, slack_thread_ts, first_ts, last_ts,"
                        + " message_count, participant_account_ids) VALUES (?, 'C1', '1.0', '1.0', '1.0', 0,"
                        + " ARRAY[?]::bigint[])",
                workspaceId,
                personId);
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
                                        .filter(real -> List.of("user", "account", "slack_thread")
                                                .contains(real.store())),
                                Stream.of(late))
                        .toArray(PersonDataContributor[]::new));

        erasure.run(admit(erasure));

        assertThat(requests.findAll())
                .singleElement()
                .satisfies(request -> assertThat(request.getState())
                        .as("erasure failure: %s", request.getFailureCode())
                        .isEqualTo(PersonDataRequest.State.COMPLETE));
        assertThat(holdsThePerson(store)).isFalse();
    }

    /**
     * Another round runs only the stores with rows left, the replies before them and the copies after them. Between two
     * rounds, another person's erasure or a capture can take the copy fence.
     */
    @Test
    void shouldRunOnlyTheStoresWithRowsLeftInAnotherRound() {
        var early = new Step("early_step");
        var grown = new Step("grown_step");
        grown.rows.add(row("a"));
        var late = new Step("late_step");
        // Its step would run again in each round that names it.
        late.live = true;
        late.afterFirstErase = () -> grown.rows.add(row("b"));
        var erasure = service(
                new SimpleMeterRegistry(),
                new Step(SlackReplyDeletion.STORE),
                early,
                grown,
                late,
                new Step(ErasureOrder.COPIES));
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
                        ErasureOrder.COPIES,
                        "fence free",
                        "fence taken",
                        SlackReplyDeletion.STORE,
                        "grown_step",
                        ErasureOrder.COPIES,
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

    /** An administrator confirms every copy outside Hephaestus before the row that names it goes. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopOnlyForACopyThatNobodyConfirmed(boolean confirmed) {
        var copies = new Step("copy_step");
        if (confirmed) copies.rows.add(copy("a"));
        var late = new Step("late_step");
        late.afterFirstErase = () -> copies.rows.add(copy("b"));
        var erasure = service(new SimpleMeterRegistry(), copies, late);
        UUID id = admit(erasure);

        erasure.run(id);

        if (!confirmed) {
            assertStopped(id, PersonDataService.WAITING_FOR_ADMINISTRATOR);
            assertThat(copies.rows).as("the row that names the copy").containsExactly(copy("b"));
            assertThat(erasure.get(id).externalDeliveries())
                    .extracting(ExternalDelivery::locator)
                    .containsExactly(COPY);
            confirm(erasure, id);
            erasure.run(id);
        }
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(copies.rows).isEmpty();
    }

    private boolean holdsThePerson(String store) {
        return Boolean.TRUE.equals(
                switch (store) {
                    case "user" ->
                        jdbc.queryForObject("SELECT name IS NOT NULL FROM \"user\" WHERE id=?", Boolean.class, userId);
                    case "account" ->
                        jdbc.queryForObject(
                                "SELECT time_zone IS NOT NULL OR status<>'DELETED' FROM account WHERE id=?",
                                Boolean.class,
                                personId);
                    default ->
                        jdbc.queryForObject(
                                "SELECT ?=ANY(participant_account_ids) FROM slack_thread", Boolean.class, personId);
                });
    }

    private void fill(String store) {
        switch (store) {
            case "user" -> {
                // The table's trigger refuses this write. Only the schema owner can write past it.
                var owner = PostgreSQLTestContainer.ownerJdbc();
                new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(owner.getDataSource())))
                        .executeWithoutResult(status -> {
                            String trigger = " TRIGGER trg_user_keeps_erasure_tombstone";
                            owner.execute("ALTER TABLE public.\"user\" DISABLE" + trigger);
                            owner.update("UPDATE public.\"user\" SET name='Person' WHERE id=?", userId);
                            owner.execute("ALTER TABLE public.\"user\" ENABLE ALWAYS" + trigger);
                        });
            }
            case "account" ->
                jdbc.update("UPDATE account SET time_zone='Europe/Berlin', version=version+1 WHERE id=?", personId);
            default -> jdbc.update("UPDATE slack_thread SET participant_account_ids=ARRAY[?]::bigint[]", personId);
        }
    }

    private UUID admit(PersonDataService erasure) {
        UUID id = Objects.requireNonNull(tx.execute(status -> erasure.preview(adminId, personId, List.of())))
                .request()
                .getId();
        confirm(erasure, id);
        return id;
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
                        }
                    };
                })
                .when(fence)
                .erase();
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, TestDataOwner.registry(), new OwnerScope(jdbc)),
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
                replyDeletions);
    }

    /** A step that deletes its rows, which the test keeps in memory. */
    private final class Step implements PersonDataCatalog.Store {
        private final String name;
        private final List<PersonDataSelection.RowKey> rows = new ArrayList<>();
        private @Nullable Runnable afterFirstErase;
        private boolean keepsRows;
        private boolean live;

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
                    .map(locator -> new ExternalDelivery(0, locator))
                    .distinct()
                    .toList();
        }
    }
}
