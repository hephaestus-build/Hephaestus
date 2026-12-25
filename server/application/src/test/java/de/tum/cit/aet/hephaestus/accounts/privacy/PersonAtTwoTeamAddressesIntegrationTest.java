package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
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
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSource;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSources;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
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
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An Outline team at two server addresses, as after a move. The same user of the same team is one person for an erasure
 * and for No AI, and stays two identities for a sign-in, an account link and an export.
 */
class PersonAtTwoTeamAddressesIntegrationTest extends BaseIntegrationTest {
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
    private AccountPurger purger;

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
    private OutlineSources outlineSources;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext beans;

    /** The stores that hold the person of these tests: the account, its links and the documents of the team. */
    private PersonDataService fewStores;

    /** No account and no connection of another test names these addresses. */
    private final String formerServer = "https://" + Unique.name("former-outline") + ".example.test";

    private final String presentServer = "https://" + Unique.name("present-outline") + ".example.test";
    private TransactionTemplate transactions;
    private String subject;
    private long former;

    @BeforeEach
    void setUpFormerAddress() {
        transactions = new TransactionTemplate(transactionManager);
        fewStores = TestErasure.of(beans)
                .only(
                        "account",
                        "identity",
                        "outline_document",
                        "outline_document_editor",
                        "outline_document_collaborator")
                .firstLook(Duration.ZERO)
                .build();
        subject = UUID.randomUUID().toString();
        former = Objects.requireNonNull(
                IdentityProviderFixtures.provider(providers, IdentityProviderType.OUTLINE, formerServer)
                        .getId());
    }

    @Test
    void shouldKeepAPersonErasedBeforeTheMoveOutOfTheDocumentsAndTheMembersAtTheNewAddress() {
        long person = signedIn("Person", former, TEAM);
        erase(person);

        // Each connection registers its address, here for the first time and then for an address that exists already.
        var first = connect(presentServer, TEAM);
        long present = provider(presentServer);
        var identity = new PersonIdentity(present, subject, TEAM);
        assertThat(removals.isRemoved(present, subject, TEAM)).isTrue();
        jdbc.update("DELETE FROM identity_restriction WHERE provider_id = ?", present);
        connect(presentServer, TEAM);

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
        var moved = connect(presentServer, TEAM);
        long present = provider(presentServer);
        var identity = new PersonIdentity(present, subject, TEAM);
        list(moved, identity);
        long listed = owner(present);
        jdbc.update("UPDATE account SET status = ? WHERE id = ?", status.name(), listed);
        var document = document(moved);
        var otherTeam = document(connect(presentServer, OTHER_TEAM));

        erase(person);

        assertPersonLeft(document);
        assertThat(documents.findById(otherTeam.getId()).orElseThrow().getCreatedBySubject())
                .isEqualTo(subject);
        assertThat(removals.isRemoved(present, subject, TEAM)).isTrue();
        assertThat(removals.isRemoved(present, subject, OTHER_TEAM)).isFalse();
        assertThat(accounts.findById(listed).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);

        // One step of the hourly sweep, which would also erase the accounts of other tests.
        assertThat(accounts.findDeleting(listed - 1, PageRequest.ofSize(1))).containsExactly(listed);
        // The purge erases through the product's own service, with every store.
        purger.purge(listed);
        ErasureFixtures.goOnPastOpenWrites(service, listed);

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
        var moved = connect(presentServer, TEAM);
        list(moved, new PersonIdentity(provider(presentServer), subject, TEAM));
        long listed = owner(provider(presentServer));
        var document = document(moved);

        var preview = fewStores
                .preview(administrator, person, linked ? List.of() : List.of(link))
                .request();
        assertThat(preview.getCountsJson()).contains("\"outline_document\":1");
        fewStores.requestErasure(preview.getId(), administrator, true, false);
        ErasureFixtures.run(fewStores, preview.getId());

        assertThat(fewStores.get(preview.getId()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertPersonLeft(document);
        assertThat(removals.isRemoved(provider(presentServer), subject, TEAM)).isTrue();
        assertThat(accounts.findById(listed).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);
    }

    /** One erasure meets an active account at one address and a blocked one at another. */
    @Test
    void shouldLeaveOutEachAddressWhereAnotherAccountThatSomeoneSignedInToLinksThePerson() {
        long person = signedIn("Person", former, TEAM);
        var moved = connect(presentServer, TEAM);
        long present = provider(presentServer);
        long active = signedIn("Active account", present, TEAM);
        var document = document(moved);
        String blockedServer = "https://" + Unique.name("blocked-outline") + ".example.test";
        connect(blockedServer, TEAM);
        long ofBlocked = provider(blockedServer);
        long blocked = signedIn("Blocked account", ofBlocked, TEAM);
        jdbc.update("UPDATE account SET status = ? WHERE id = ?", Account.Status.BLOCKED.name(), blocked);
        // The same address in a second spelling is a second row, and only the first one has the link.
        connect(presentServer + "/", TEAM);
        long spelled = provider(presentServer + "/");
        assertThat(spelled).isNotEqualTo(present);

        erase(person);
        connect(presentServer, TEAM);
        connect(presentServer + "/", TEAM);
        connect(blockedServer, TEAM);

        assertThat(removals.isRemoved(former, subject, TEAM)).isTrue();
        assertThat(removals.isRemoved(present, subject, TEAM)).isFalse();
        assertThat(removals.isRemoved(spelled, subject, TEAM)).isFalse();
        assertThat(removals.isRemoved(ofBlocked, subject, TEAM)).isFalse();
        assertThat(removals.removedAccounts(Set.of(active))).isEmpty();
        assertThat(removals.removedAccounts(Set.of(blocked))).isEmpty();
        assertThat(accounts.findById(active).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
        assertThat(accounts.findById(blocked).orElseThrow().getStatus()).isEqualTo(Account.Status.BLOCKED);
        assertThat(documents.findById(document.getId()).orElseThrow().getCreatedBySubject())
                .isEqualTo(subject);

        erase(active);

        assertThat(removals.isRemoved(present, subject, TEAM)).isTrue();
        assertThat(removals.isRemoved(ofBlocked, subject, TEAM)).isFalse();
        assertPersonLeft(document);
    }

    /** The unclaimed account is at an address that the erasure leaves out, so its own erasure would never find an end. */
    @Test
    void shouldLeaveAnUnclaimedAccountAtAnAddressWhereSomeoneSignedInToAnotherOne() {
        long person = signedIn("Person", former, TEAM);
        connect(presentServer, TEAM);
        signedIn("Other account", provider(presentServer), TEAM);
        var otherSpelling = connect(presentServer + "/", TEAM);
        long spelled = provider(presentServer + "/");
        list(otherSpelling, new PersonIdentity(spelled, subject, TEAM));

        erase(person);

        assertThat(accounts.findById(owner(spelled)).orElseThrow().getStatus()).isEqualTo(Account.Status.UNCLAIMED);
    }

    @Test
    void shouldGiveNoSignInNoLinkAndNoExportAcrossAddresses() {
        long person = signedIn("Person", former, TEAM);
        long administrator = administrator();
        var own = document(connect(formerServer, TEAM), "own words");
        document(connect(presentServer, TEAM));
        var present = new PersonIdentity(provider(presentServer), subject, TEAM);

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
        var document = document(connect(choiceAtFormer ? presentServer : formerServer, TEAM));
        var otherTeam = document(connect(choiceAtFormer ? presentServer : formerServer, OTHER_TEAM));
        if (!choiceAtFormer) connect(presentServer, TEAM);
        long chosen = choiceAtFormer ? former : provider(presentServer);
        assertThat(projected(document)).isTrue();

        long person = signedIn("Person", chosen, TEAM);
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", AiChoice.NO_AI.name(), person);

        assertThat(projected(document)).isFalse();
        assertThat(projected(otherTeam)).isTrue();
        assertThat(resolver.accountsAtOtherAddresses(
                        new PersonIdentity(choiceAtFormer ? provider(presentServer) : former, subject, TEAM)))
                .containsExactly(person);
    }

    /** Without a team, the choice counts at the linked server only, for each way in which a document names a person. */
    @ParameterizedTest
    @ValueSource(strings = {"created_by_subject", "updated_by_subject", "collaborator_subjects"})
    void shouldKeepADocumentFromAiWhenAPersonThatItNamesChoseNoAiAtItsServer(String named) {
        var document = document(connect(formerServer, TEAM));
        var elsewhere = document(connect(presentServer, TEAM));
        for (String other : List.of("created_by_subject", "updated_by_subject", "collaborator_subjects")) {
            if (!other.equals(named))
                jdbc.update(
                        "UPDATE outline_document SET " + other + " = NULL WHERE id IN (?, ?)",
                        document.getId(),
                        elsewhere.getId());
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
        var document = document(connect(presentServer, TEAM));
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", AiChoice.NO_AI.name(), person);
        assertThat(projected(document)).isTrue();

        erase(person);
        connect(presentServer, TEAM);

        assertThat(removals.isRemoved(former, subject, TEAM)).isTrue();
        assertThat(removals.isRemoved(provider(presentServer), subject, TEAM)).isFalse();
        assertThat(documents.findById(document.getId()).orElseThrow().getCreatedBySubject())
                .isEqualTo(subject);
    }

    /** A sync that admitted the person at one address ends before an erasure from the other selects their rows. */
    @Test
    void shouldShareOneWriteLockBetweenTheAddresses() {
        connect(presentServer, TEAM);
        var writer = List.of(new PersonIdentity(provider(presentServer), subject, TEAM));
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
                    formerServer,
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
        ErasureFixtures.eraseAccount(fewStores, person);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_data_request WHERE state <> 'COMPLETE'"
                                + " AND scope_json::jsonb ->> 'accountId' = ?",
                        Long.class,
                        Long.toString(person)))
                .isZero();
    }

    private <T> T inTransaction(Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> read.get()));
    }

    private void assertPersonLeft(OutlineDocument document) {
        var erased = documents.findById(document.getId()).orElseThrow();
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
    private OutlineSource withoutTeam(OutlineDocument document) {
        var stored = source(document);
        return new OutlineSource(
                stored.connectionId(), stored.workspaceId(), true, stored.serverUrl(), stored.origin(), null);
    }

    private OutlineSource source(OutlineDocument document) {
        var source = outlineSources
                .find(document.getWorkspaceId(), document.getConnectionId())
                .orElseThrow();
        assertThat(source.active()).isTrue();
        return source;
    }

    private boolean projected(OutlineDocument document, OutlineSource source) {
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
