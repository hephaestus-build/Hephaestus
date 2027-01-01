package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountHardDeleteSweeper;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * An Outline team at two server addresses, as after a move. The same user of the same team is one person for an erasure
 * and for No AI, and stays two identities for a sign-in, an account link and an export.
 */
class PersonAtTwoTeamAddressesIntegrationTest extends BaseIntegrationTest {
    private static final String FORMER = "https://former-outline.example.test";
    private static final String PRESENT = "https://present-outline.example.test";
    private static final String TEAM = "team-one";
    private static final String OTHER_TEAM = "team-two";
    private static final String NAME = "Name from the mirror";
    private static final String WORDS = "needle in the words of the team";

    @Autowired
    private PersonDataService service;

    @Autowired
    private PersonDataDelivery delivery;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private AccountHardDeleteSweeper sweeper;

    @Autowired
    private AccountService accountService;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRoster roster;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private Outline outlineSources;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    private TransactionTemplate transactions;
    private String subject;
    private long former;

    @BeforeEach
    void setUpFormerAddress() {
        databaseTestUtils.cleanDatabase();
        transactions = new TransactionTemplate(transactionManager);
        subject = UUID.randomUUID().toString();
        former = Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, FORMER))
                .getId());
    }

    @Test
    void shouldKeepAPersonErasedBeforeTheMoveOutOfTheDocumentsAndTheMembersAtTheNewAddress() {
        long person = signedIn("Person", former, TEAM);
        erase(person);

        // Each connection registers its address, here for the first time and then for an address that exists already.
        var first = connect(PRESENT, TEAM);
        long present = provider(PRESENT);
        var identity = new PersonIdentity(present, subject, TEAM);
        assertThat(removals.isRemoved(present, subject, TEAM)).isTrue();
        jdbc.update("DELETE FROM identity_restriction WHERE provider_id = ?", present);
        connect(PRESENT, TEAM);

        assertThat(removals.isRemoved(present, subject, TEAM)).isTrue();
        assertThat(admits(identity)).isFalse();
        list(first, identity);
        assertThat(links(present)).isZero();
        assertThat(removals.isRemoved(present, subject, OTHER_TEAM)).isFalse();
        assertThat(removals.isRemoved(present, subject, null)).isFalse();
    }

    /** A restore recovery can block an account that nobody signed in to. */
    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"UNCLAIMED", "BLOCKED"})
    void shouldEraseThePersonAtTheNewAddressWhenTheAccountLinksOnlyTheFormerOne(Account.Status status) {
        long person = signedIn("Person", former, TEAM);
        var moved = connect(PRESENT, TEAM);
        long present = provider(PRESENT);
        var identity = new PersonIdentity(present, subject, TEAM);
        list(moved, identity);
        long listed = owner(present);
        jdbc.update("UPDATE account SET status = ? WHERE id = ?", status.name(), listed);
        var document = document(moved);
        var otherTeam = document(connect(PRESENT, OTHER_TEAM));

        erase(person);

        assertPersonLeft(document);
        assertThat(documents.findById(otherTeam.getId()).orElseThrow().getCreatedBySubject())
                .isEqualTo(subject);
        assertThat(removals.isRemoved(present, subject, TEAM)).isTrue();
        assertThat(removals.isRemoved(present, subject, OTHER_TEAM)).isFalse();
        assertThat(accounts.findById(listed).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);

        sweeper.sweepNow();

        var gone = accounts.findById(listed).orElseThrow();
        assertThat(gone.getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(gone.getDisplayName()).isNotEqualTo(NAME);
        assertThat(links(present)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM membership WHERE account_id = ?", Long.class, listed))
                .isZero();
    }

    /** The administrator's erasure takes the same path, also for an identity that no account links. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEraseThePersonAtBothAddressesWhenAnAdministratorErases(boolean linked) {
        long administrator = administrator();
        var link = new PersonIdentity(former, subject, TEAM);
        Long person = linked ? signedIn("Person", former, TEAM) : null;
        var moved = connect(PRESENT, TEAM);
        list(moved, new PersonIdentity(provider(PRESENT), subject, TEAM));
        long listed = owner(provider(PRESENT));
        var document = document(moved);

        var preview = service.preview(administrator, person, linked ? List.of() : List.of(link))
                .request();
        assertThat(preview.getCountsJson()).contains("\"outline_document\":1");
        service.requestErasure(preview.getId(), administrator, true, false);
        service.run(preview.getId());

        assertThat(service.get(preview.getId()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertPersonLeft(document);
        assertThat(removals.isRemoved(provider(PRESENT), subject, TEAM)).isTrue();
        assertThat(accounts.findById(listed).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);
    }

    /** The unclaimed account has the lowest ID, so a block takes it before the account of the admin. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotDeadlockWithABlockOfTheAccountAtTheOtherAddress(boolean byAdministrator) {
        var moved = connect(PRESENT, TEAM);
        list(moved, new PersonIdentity(provider(PRESENT), subject, TEAM));
        long listed = owner(provider(PRESENT));
        long administrator = administrator();
        Runnable erasure;
        if (byAdministrator) {
            UUID request = service.preview(administrator, null, List.of(new PersonIdentity(former, subject, TEAM)))
                    .request()
                    .getId();
            erasure = () -> service.requestErasure(request, administrator, true, false);
        } else {
            long person = signedIn("Person", former, TEAM);
            jdbc.update("UPDATE account SET app_role = 'APP_ADMIN' WHERE id = ?", person);
            erasure = () -> service.eraseForAccount(person);
        }

        var met = meetings.meet(
                Tx.stopping(
                        () -> {
                            erasure.run();
                            return true;
                        },
                        "FOR NO KEY UPDATE"),
                Tx.running(() -> assertThatThrownBy(
                                () -> accountService.adminSetStatus(listed, Account.Status.BLOCKED, administrator))
                        .isInstanceOf(ResponseStatusException.class)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(accounts.findById(listed).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);
    }

    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"ACTIVE", "BLOCKED"})
    void shouldLeaveOutAnAddressWhereAnotherAccountThatSomeoneSignedInToLinksThePerson(Account.Status status) {
        long person = signedIn("Person", former, TEAM);
        var moved = connect(PRESENT, TEAM);
        long present = provider(PRESENT);
        long other = signedIn("Other account", present, TEAM);
        jdbc.update("UPDATE account SET status = ? WHERE id = ?", status.name(), other);
        var document = document(moved);
        // The same address in a second spelling is a second row, and only the first one has the link.
        connect(PRESENT + "/", TEAM);
        long spelled = provider(PRESENT + "/");
        assertThat(spelled).isNotEqualTo(present);

        erase(person);
        connect(PRESENT, TEAM);
        connect(PRESENT + "/", TEAM);

        assertThat(removals.isRemoved(former, subject, TEAM)).isTrue();
        assertThat(removals.isRemoved(present, subject, TEAM)).isFalse();
        assertThat(removals.isRemoved(spelled, subject, TEAM)).isFalse();
        assertThat(removals.removedAccounts(Set.of(other))).isEmpty();
        assertThat(accounts.findById(other).orElseThrow().getStatus()).isEqualTo(status);
        assertThat(documents.findById(document.getId()).orElseThrow().getCreatedBySubject())
                .isEqualTo(subject);

        erase(other);

        assertThat(removals.isRemoved(present, subject, TEAM)).isTrue();
        assertPersonLeft(document);
    }

    /** The unclaimed account is at an address that the erasure leaves out, so its own erasure would never find an end. */
    @Test
    void shouldLeaveAnUnclaimedAccountAtAnAddressWhereSomeoneSignedInToAnotherOne() {
        long person = signedIn("Person", former, TEAM);
        connect(PRESENT, TEAM);
        signedIn("Other account", provider(PRESENT), TEAM);
        var otherSpelling = connect(PRESENT + "/", TEAM);
        long spelled = provider(PRESENT + "/");
        list(otherSpelling, new PersonIdentity(spelled, subject, TEAM));

        erase(person);

        assertThat(accounts.findById(owner(spelled)).orElseThrow().getStatus()).isEqualTo(Account.Status.UNCLAIMED);
    }

    @Test
    void shouldGiveNoSignInNoLinkAndNoExportAcrossAddresses() {
        long person = signedIn("Person", former, TEAM);
        long administrator = administrator();
        var own = document(connect(FORMER, TEAM), "own words");
        document(connect(PRESENT, TEAM));
        var present = new PersonIdentity(provider(PRESENT), subject, TEAM);

        assertThat(resolver.accountFor(present)).isEmpty();
        assertThat(inTransaction(() -> resolver.resolve(person, List.of())).identities())
                .doesNotContain(present);
        UUID request =
                service.preview(administrator, person, List.of()).request().getId();
        delivery.deliver(request, administrator);
        String export = new String(
                delivery.render(request, PersonActFixture.self(person)).orElseThrow(), StandardCharsets.UTF_8);

        assertThat(export)
                .contains("own words", own.getDocumentId())
                .contains(request.toString())
                .doesNotContain(WORDS)
                .as("a count would tell the person what the other address holds")
                .doesNotContain("counts_json");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepADocumentFromAiWhenThePersonChoseNoAiAtTheOtherAddress(boolean choiceAtFormer) {
        var document = document(connect(choiceAtFormer ? PRESENT : FORMER, TEAM));
        var otherTeam = document(connect(choiceAtFormer ? PRESENT : FORMER, OTHER_TEAM));
        if (!choiceAtFormer) connect(PRESENT, TEAM);
        long chosen = choiceAtFormer ? former : provider(PRESENT);
        assertThat(projected(document)).isTrue();

        long person = signedIn("Person", chosen, TEAM);
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", AiChoice.NO_AI.name(), person);

        assertThat(projected(document)).isFalse();
        assertThat(projected(otherTeam)).isTrue();
        assertThat(resolver.accountsAtOtherAddresses(
                        new PersonIdentity(choiceAtFormer ? provider(PRESENT) : former, subject, TEAM)))
                .containsExactly(person);
    }

    /** Without a team, the choice counts at the linked server only, for each way in which a document names a person. */
    @ParameterizedTest
    @ValueSource(strings = {"created_by_subject", "updated_by_subject", "collaborator_subjects"})
    void shouldKeepADocumentFromAiWhenAPersonThatItNamesChoseNoAiAtItsServer(String named) {
        var document = document(connect(FORMER, TEAM));
        var elsewhere = document(connect(PRESENT, TEAM));
        for (String other : List.of("created_by_subject", "updated_by_subject", "collaborator_subjects")) {
            if (!other.equals(named)) jdbc.update("UPDATE outline.document SET " + other + " = NULL");
        }
        long person = signedIn("Person", former, "");
        assertThat(projected(document, withoutTeam(document))).as("no answer").isTrue();

        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", AiChoice.NO_AI.name(), person);

        assertThat(projected(document, withoutTeam(document))).isFalse();
        assertThat(projected(elsewhere, withoutTeam(elsewhere))).isTrue();
    }

    @Test
    void shouldKeepALinkWithoutATeamAtItsOwnAddress() {
        long person = signedIn("Person", former, "");
        var document = document(connect(PRESENT, TEAM));
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", AiChoice.NO_AI.name(), person);
        assertThat(projected(document)).isTrue();

        erase(person);
        connect(PRESENT, TEAM);

        assertThat(removals.isRemoved(former, subject, TEAM)).isTrue();
        assertThat(removals.isRemoved(provider(PRESENT), subject, TEAM)).isFalse();
        assertThat(documents.findById(document.getId()).orElseThrow().getCreatedBySubject())
                .isEqualTo(subject);
    }

    /** A sync that admitted the person at one address ends before an erasure from the other selects their rows. */
    @Test
    void shouldShareOneWriteLockBetweenTheAddresses() {
        connect(PRESENT, TEAM);
        var writer = List.of(new PersonIdentity(provider(PRESENT), subject, TEAM));
        var erasure = List.of(new PersonIdentity(former, subject, TEAM));

        transactions.executeWithoutResult(status -> {
            assertThat(removals.holdForWrite(writer)).isTrue();
            assertThatThrownBy(() -> eraserIn(erasure))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            cause -> assertThat(cause.getSQLState()).isEqualTo("55P03"));
        });
        eraserIn(erasure);
    }

    /** During a rolling upgrade, a server of the last release takes only the key with the address. */
    @Test
    void shouldWaitForAWriterThatTakesOnlyTheKeyOfTheLastRelease() {
        var erasure = List.of(new PersonIdentity(former, subject, TEAM));

        transactions.executeWithoutResult(status -> {
            jdbc.query(
                    "SELECT pg_advisory_xact_lock_shared("
                            + "hashtextextended(jsonb_build_array('OUTLINE',?::text,?::text)::text,0))",
                    row -> {},
                    FORMER,
                    subject);
            assertThatThrownBy(() -> eraserIn(erasure))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            cause -> assertThat(cause.getSQLState()).isEqualTo("55P03"));
        });
    }

    /** Takes the erasure's lock in a transaction of its own, and gives up at once when a writer holds it. */
    private void eraserIn(List<PersonIdentity> people) {
        var own = new TransactionTemplate(transactionManager);
        own.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        own.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '200ms'");
            removals.holdForErasure(people);
        });
    }

    private void erase(long person) {
        service.eraseForAccount(person);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_data_request WHERE state <> 'COMPLETE'", Long.class))
                .isZero();
    }

    private <T> T inTransaction(Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> read.get()));
    }

    private void assertPersonLeft(OutlineDocument document) {
        var erased = documents
                .findByWorkspaceIdAndId(document.getWorkspaceId(), document.getId())
                .orElseThrow();
        assertThat(erased.getCreatedBySubject()).isNull();
        assertThat(erased.getCreatedByName()).isNull();
        assertThat(erased.getUpdatedBySubject()).isNull();
        assertThat(erased.getUpdatedByName()).isNull();
        assertThat(erased.getCollaboratorSubjects()).isNullOrEmpty();
        assertThat(erased.getBodyMarkdown()).isEqualTo(WORDS);
    }

    private boolean projected(OutlineDocument document) {
        return projected(document, source(document));
    }

    /** The database admits no active Outline connection without a team, but the query must answer for such a source. */
    private Server withoutTeam(OutlineDocument document) {
        var stored = source(document);
        return OutlineClientFixture.server(
                stored.connectionId(), stored.workspaceId(), true, stored.serverUrl(), stored.origin(), null);
    }

    private Server source(OutlineDocument document) {
        var source = outlineSources
                .recorded(document.getWorkspaceId(), document.getConnectionId())
                .orElseThrow();
        assertThat(source.active()).isTrue();
        return source;
    }

    private boolean projected(OutlineDocument document, Server source) {
        long workspace = document.getWorkspaceId();
        long id = Objects.requireNonNull(document.getId());
        boolean read = documents
                .findByWorkspaceIdAndIdForProjection(workspace, source, id)
                .isPresent();
        assertThat(documents.searchByRelevance(workspace, source, "needle", 10).isEmpty())
                .as("the search answers as the read by ID")
                .isEqualTo(!read);
        assertThat(documents
                        .findForProjection(workspace, source, Pageable.unpaged())
                        .isEmpty())
                .as("the list answers as the read by ID")
                .isEqualTo(!read);
        return read;
    }

    private boolean admits(PersonIdentity identity) {
        return Boolean.TRUE.equals(transactions.execute(status -> removals.holdForWrite(List.of(identity))));
    }

    /** Lists the person as a member, as a sync does for the author of a document. */
    private void list(Connection connection, PersonIdentity identity) {
        transactions.executeWithoutResult(
                status -> roster.admitMembers(connection.getWorkspaceId(), Map.of(identity, NAME)));
    }

    private long links(long provider) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM identity WHERE provider_id = ? AND provider_user_key = ?",
                Long.class,
                provider,
                subject));
    }

    private long owner(long provider) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT account_id FROM identity WHERE provider_id = ? AND provider_user_key = ?",
                Long.class,
                provider,
                subject));
    }

    private long provider(String origin) {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, origin)
                .orElseThrow()
                .getId());
    }

    private long administrator() {
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        return Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }

    private long signedIn(String name, long provider, String team) {
        var account = accounts.saveAndFlush(new Account(name));
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(provider);
        link.setProviderUserKey(subject);
        link.setProviderTeamId(team);
        identities.saveAndFlush(link);
        return Objects.requireNonNull(account.getId());
    }

    private Connection connect(String origin, String team) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("team-" + UUID.randomUUID()));
        return ConnectionFixtures.connect(
                lifecycle,
                connections.saveAndFlush(
                        new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(origin, team))));
    }

    private OutlineDocument document(Connection connection) {
        return document(connection, WORDS);
    }

    private OutlineDocument document(Connection connection, String words) {
        var document = new OutlineDocument();
        document.setWorkspaceId(connection.getWorkspaceId());
        document.setConnectionId(Objects.requireNonNull(connection.getId()));
        document.setDocumentId(UUID.randomUUID().toString());
        document.setItemId(WorkFixtures.supply(
                        document.getWorkspaceId(),
                        document.getConnectionId(),
                        new ItemKind(ItemKind.DOCUMENT),
                        document.getDocumentId(),
                        null)
                .itemId());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setTitle("Document of the team");
        document.setBodyMarkdown(words);
        document.setCreatedBySubject(subject);
        document.setCreatedByName(NAME);
        document.setUpdatedBySubject(subject);
        document.setUpdatedByName(NAME);
        document.setCollaboratorSubjects(List.of(subject));
        return documents.saveAndFlush(document);
    }
}
