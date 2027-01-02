package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitErasure;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitErasureRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitFileChange;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitPersonAddresses;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorAccountRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitPersonDataCatalog;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Git keeps the message, the emails and the file list of a commit, so a sync, a push and a clone bring them again. What
 * an erasure removed from a commit stays removed, and the other people on it keep their part.
 */
class CommitsStayErasedIntegrationTest extends BaseIntegrationTest {
    private static final long ERASED_NATIVE_ID = 961_930_003L;
    private static final String ERASED = "Erased@example.com";
    private static final String OTHER = "other@example.com";
    private static final String SHA = "a".repeat(40);
    private static final Instant AT = Instant.parse("2026-01-03T10:11:12Z");

    /** Where a commit holds the person. */
    private enum Place {
        AUTHOR,
        COMMITTER,
        CO_AUTHOR;

        private boolean wrote() {
            return this != COMMITTER;
        }
    }

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitErasure commitErasure;

    @Autowired
    private CommitPersonAddresses addresses;

    @Autowired
    private ErasedAddresses erasedAddresses;

    @Autowired
    private GitActors contributors;

    @Autowired
    private CommitDetailsPersister persister;

    @Autowired
    private GitPersonDataCatalog catalog;

    @Autowired
    private GitActorAccountRepository corrections;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CommitErasureRepository erasures;

    private StoredWorkFixtures.Place firstRepository;
    private long provider;
    private long repository;

    @BeforeEach
    void aRepository() {
        databaseTestUtils.cleanDatabase();
        var gitHub = IdentityProviderFixtures.gitHub(providers);
        provider = Objects.requireNonNull(gitHub.getId());
        firstRepository = StoredWorkFixtures.place(jdbc, gitHub, "commits-stay/erased", 961_930_101L, "PUBLIC");
        repository = firstRepository.id();
    }

    @Test
    void shouldKeepAnActorThatTheCaptureMovesToAnotherRole() {
        var ada = new CommitObservation.Actor(null, "ada@example.org", "Ada");
        var bea = new CommitObservation.Actor(null, "bea@example.org", "Bea");
        new CommitObservation(repository, SHA, "Title", null, AT, AT, ada, bea).storePush(commits, false, 1);

        new CommitObservation(repository, SHA, "Title", null, AT, AT, bea, ada).storeGitCapture(commits, 1, 1, 1);

        assertThat(jdbc.queryForList("""
                SELECT ca.role || ':' || a.name FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id
                WHERE ca.repository_id=?
                """, String.class, repository))
                .containsExactlyInAnyOrder("AUTHOR:Bea", "COMMITTER:Ada");
    }

    @Test
    void shouldReplaceOnlyThePartialActorOfTheRepositoryBeingSynced() {
        var second = StoredWorkFixtures.place(
                jdbc, IdentityProviderFixtures.gitHub(providers), "commits-stay/second", 961_930_102L, "PUBLIC");
        long workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(961_930_201L, "commits-stay"),
                        961_930_202L)
                .getId();
        long connection = WorkspaceTestFixtures.sourceId(workspace);
        StoredWorkFixtures.connect(jdbc, workspace, connection, firstRepository);
        StoredWorkFixtures.connect(jdbc, workspace, connection, second);
        erase(commit(Place.AUTHOR), Place.AUTHOR);
        long detached = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO git.actor(repository_id, server_id, name, email)
                SELECT id, server_id, 'Partial', ? FROM git.repository WHERE id=? RETURNING id
                """, Long.class, OTHER, second.id()));

        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> erasures.deleteDetachedActor(repository, detached));
        syncAfterPush(repository);
        assertThat(jdbc.queryForList("SELECT id FROM git.actor WHERE name='Partial'", Long.class))
                .containsExactly(detached);

        syncAfterPush(second.id());
        assertThat(jdbc.queryForList("""
                SELECT id FROM git.actor WHERE name IN ('Partial', 'Gone') OR lower(email)=lower(?)
                """, Long.class, ERASED)).isEmpty();
    }

    private void syncAfterPush(long id) {
        var author = new CommitObservation.Actor(null, ERASED, "Gone");
        String next = "b".repeat(40);
        new CommitObservation(
                        id, next, "Title", null, AT, AT, author, new CommitObservation.Actor(null, OTHER, "Partial"))
                .storePush(commits, false, 1);
        new CommitObservation(id, next, "Title", null, AT, AT, author, new CommitObservation.Actor(null, OTHER, "Full"))
                .storeGitCapture(commits, 1, 1, 1);
        long commit = Objects.requireNonNull(
                commits.findByShaAndRepositoryId(next, id).orElseThrow().getId());
        assertThat(marksOf(commit)).isEqualTo("true true false");
        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldKeepAnErasedPersonsPartRemovedWhenASyncAPushAndACloneReadTheCommitAgain(Place place) {
        long commit = commit(place);
        erase(commit, place);

        readAgain(commit, place);

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(emailsOf(commit)).as("the other people keep their emails").containsOnly(OTHER);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
    }

    /** The first capture of a stored commit brings the file list. Only the list of an erased author stays away. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldStoreTheFileListOfALaterCloneOnlyWhenNoErasedPersonWroteTheCommit(Place place) {
        long commit = commit(place);
        erase(commit, place);

        assertThat(capture(place)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(filesOf(commit)).isEqualTo(place.wrote() ? List.of() : List.of("secret-plan.md"));
        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
    }

    /** GitHub names the erased account on a commit that no link connected to it, for example a new one. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldRemoveAnErasedPersonsPartWhenTheProviderNamesThemOnAnUnlinkedCommit(Place place) {
        long commit = commit(place);
        assertThat(capture(place)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        commitErasure.markActors(commit, place == Place.AUTHOR, place == Place.CO_AUTHOR, place == Place.COMMITTER);

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(filesOf(commit)).isEqualTo(place.wrote() ? List.of() : List.of("secret-plan.md"));
        // An unlinked co-author who is already stored stays: nothing says which co-author the provider named.
        if (place != Place.CO_AUTHOR) assertThat(emailsOf(commit)).containsOnly(OTHER);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
    }

    /** An erased co-author must not remove the primary author's link. */
    @Test
    void shouldPreserveTheLiveAuthorOfACoAuthoredCommit() {
        long commit = commit(Place.CO_AUTHOR);
        long live = user(961_930_005L, "live");
        linkRole(commit, Place.AUTHOR, live);
        erase(commit, Place.CO_AUTHOR);
        assertThat(new GitActorRows(jdbc).account(commit, "AUTHOR")).isEqualTo(live);
        assertThat(marksOf(commit)).isEqualTo("true false false");
        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    /**
     * A link that a race or an earlier release left: the next write to the commit also removes the stored file list.
     */
    @Test
    void shouldRemoveTheFileListWhenACommitThatStillNamesAnErasedAuthorIsWrittenAgain() {
        long commit = commit(Place.AUTHOR);
        assertThat(capture(Place.AUTHOR)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        long erased = user(ERASED_NATIVE_ID, "erased");
        linkRole(commit, Place.AUTHOR, erased);
        restrict();

        readAgain(commit, Place.AUTHOR);

        assertThat(filesOf(commit)).isEmpty();
        assertThat(marksOf(commit)).isEqualTo("true true false");
    }

    /** The capture's own write sets the mark, so a capture that asked for the mark before it would store the files. */
    @Test
    void shouldStoreNoFileListWhenTheCaptureItselfNamesTheErasedAuthor() {
        long commit = commit(Place.AUTHOR);
        long erased = user(ERASED_NATIVE_ID, "erased");
        restrict();

        assertThat(capture(Place.AUTHOR, email -> ERASED.equals(email) ? erased : null))
                .isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(filesOf(commit)).isEmpty();
        assertThat(marksOf(commit)).isEqualTo("true true false");
    }

    /** An erasure selects its rows and can then wait, and a first capture stores the file list in that time. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "CO_AUTHOR"})
    void shouldRemoveTheFileListThatACaptureStoresWhileTheErasureWaits(Place place) {
        long commit = commit(place);
        long erased = link(commit, place);
        restrict();
        var erasure = new Erasure(erased);
        assertThat(capture(place)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        assertThat(filesOf(commit))
                .as("the capture writes the link of the author, so it already sets the mark of an erased one")
                .isEqualTo(place == Place.AUTHOR ? List.of() : List.of("secret-plan.md"));

        erasure.run();

        assertThat(filesOf(commit)).isEmpty();
        assertThat(textOf(commit)).isEqualTo(" null");
    }

    /** The provider can say that the email belongs to somebody else while the erasure waits. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldKeepACommitThatACorrectionGivesToAnotherPersonWhileTheErasureWaits(Place place) {
        long commit = commit(place);
        assertThat(capture(place)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        correct(OTHER, user(961_930_006L, "colleague"));
        long erased = link(commit, place);
        restrict();
        var erasure = new Erasure(erased);
        var emails = emailsOf(commit);
        long live = user(961_930_005L, "live");
        correct(ERASED, live);

        assertThat(erasure.run()).containsEntry("git.actor", 0L).containsEntry("git.commit", 0L);

        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(filesOf(commit)).containsExactly("secret-plan.md");
        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(emailsOf(commit)).containsExactlyInAnyOrderElementsOf(emails);
        assertThat(jdbc.queryForList(
                        "SELECT l.user_id FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL WHERE ca.commit_id=? AND a.email=?",
                        Long.class,
                        commit,
                        ERASED))
                .containsExactly(live);
    }

    /** The correction moves one role at a time, so the first move finds the other link still at the erased person. */
    @ParameterizedTest
    @ValueSource(strings = {ERASED, "erased.work@example.com"})
    void shouldKeepBothRolesWhenACorrectionMovesThemWhileTheErasureWaits(String committerEmail) {
        long commit = commit(Place.AUTHOR);
        assertThat(capture(Place.AUTHOR)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        long erased = link(commit, Place.AUTHOR);
        new GitActorRows(jdbc).address(commit, "COMMITTER", committerEmail);
        linkRole(commit, Place.COMMITTER, erased);
        restrict();
        var erasure = new Erasure(erased);
        long live = user(961_930_005L, "live");
        correct(committerEmail, live);
        correct(ERASED, live);

        erasure.run();

        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(filesOf(commit)).containsExactly("secret-plan.md");
        assertThat(emailsOf(commit)).containsExactlyInAnyOrder(ERASED, committerEmail);
        assertThat(new GitActorRows(jdbc).account(commit, "AUTHOR")).isEqualTo(live);
        assertThat(new GitActorRows(jdbc).account(commit, "COMMITTER")).isEqualTo(live);
    }

    /** A role that already points at an erased actor can never be reassigned. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldKeepTheErasedActorWhenAnotherContributorArrives(Place place) {
        long commit = commit(place);
        erase(commit, place);
        contributors.upsertContributor(commit, user(961_930_005L, "live"), place.name(), "Live", "live@example.com", 0);
        contributors.upsertContributor(commit, null, place.name(), "Unknown", "unknown@example.com", 0);
        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    /** The erasure stops after it decided that the text stays, and the co-author's link is cleared before it goes on. */
    @Test
    void shouldKeepTheFileListWithTheMessageWhenALinkIsClearedWhileTheErasureIsStopped() {
        long commit = commit(Place.CO_AUTHOR);
        assertThat(capture(Place.CO_AUTHOR)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        correct(OTHER, user(961_930_006L, "colleague"));
        long erased = link(commit, Place.CO_AUTHOR);
        restrict();
        var erasure = new Erasure(erased);
        correct(ERASED, user(961_930_005L, "live"));
        erasure.runThrough("git.actor");
        correct(ERASED, 0);

        erasure.run();

        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(filesOf(commit)).containsExactly("secret-plan.md");
    }

    /** A link that the provider's answer only cleared names nobody else, so the commit can still be the person's. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldEraseACommitWhoseLinkIsClearedWhileTheErasureWaits(Place place) {
        long commit = commit(place);
        assertThat(capture(place)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        correct(OTHER, user(961_930_006L, "colleague"));
        long erased = link(commit, place);
        restrict();
        var erasure = new Erasure(erased);
        correct(ERASED, 0);

        erasure.run();

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(filesOf(commit)).isEqualTo(place.wrote() ? List.of() : List.of("secret-plan.md"));
        assertThat(emailsOf(commit)).containsOnly(OTHER);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
    }

    /**
     * The erased person's stored profile keeps its email until the last steps of the erasure, so a sync can still
     * propose them by that email. The provider's own link to somebody else is better evidence.
     */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldKeepACommitOfAnotherPersonWhenAStoredEmailNamesTheErasedPerson(Place place) {
        long commit = commit(place);
        long live = user(961_930_005L, "live");
        linkRole(commit, place, live);
        long erased = user(ERASED_NATIVE_ID, "erased");
        restrict();

        storeFromStoredEmail(place, erased);
        assertThat(textOf(commit)).as("before a Git capture").isEqualTo("Headline Body");
        assertThat(capture(place, email -> ERASED.equals(email) ? erased : null))
                .isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(new GitActorRows(jdbc).account(commit, place.name())).isEqualTo(live);
        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(filesOf(commit)).containsExactly("secret-plan.md");
        assertThat(emailsOf(commit)).contains(ERASED);
    }

    /** Only the first Git capture brings the complete message, so a commit that takes no mark must get it then. */
    @Test
    void shouldStoreTheMessageOfAnotherAuthorWhenAStoredEmailNamesTheErasedPerson() {
        long commit = commit(Place.AUTHOR);
        long live = user(961_930_005L, "live");
        linkRole(commit, Place.AUTHOR, live);
        jdbc.update("UPDATE git.commit SET message = '', message_body = NULL WHERE id = ?", commit);
        long erased = user(ERASED_NATIVE_ID, "erased");
        restrict();

        assertThat(capture(Place.AUTHOR, email -> ERASED.equals(email) ? erased : null))
                .isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(marksOf(commit)).isEqualTo("false false false");
    }

    /** Without a link to somebody else, the stored email decides. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldMarkACommitThatNamesNobodyElseWhenAStoredEmailNamesTheErasedPerson(Place place) {
        long commit = commit(place);
        long erased = user(ERASED_NATIVE_ID, "erased");
        restrict();

        storeFromStoredEmail(place, erased);

        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    /** A GitLab push names only the author, so the sync after the erasure is the first to bring the committer. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldStoreNoEmailInTheOtherRoleWhenALaterSyncBringsTheSameOne(Place place) {
        long commit = commit(place == Place.AUTHOR ? ERASED : null, place == Place.COMMITTER ? ERASED : null);
        contributors.upsertContributor(commit, null, place.name(), "Name", ERASED, 0);
        erase(commit, place);

        observed(ERASED, ERASED.toLowerCase(Locale.ROOT)).storeEmailResolvedCommit(commits);
        contributors.upsertContributor(commit, null, "AUTHOR", "Name", ERASED, 0);
        contributors.upsertContributor(commit, null, "COMMITTER", "Name", ERASED, 0);

        assertThat(emailsOf(commit)).isEmpty();
        assertThat(marksOf(commit)).isEqualTo("true true true");
        assertThat(textOf(commit)).isEqualTo(" null");
    }

    /** Only one of the two roles has the link, and both already hold the email. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldEraseBothRolesWhenTheyHoldTheSameEmailAndOnlyOneIsLinked(Place place) {
        long commit = commit(ERASED, ERASED);
        contributors.upsertContributor(commit, null, "AUTHOR", "Name", ERASED, 0);
        contributors.upsertContributor(commit, null, "COMMITTER", "Name", ERASED, 0);
        long erased = linkRole(commit, place, user(ERASED_NATIVE_ID, "erased"));
        restrict();

        eraseLinked(erased);

        assertThat(emailsOf(commit)).isEmpty();
        assertThat(marksOf(commit)).isEqualTo("true true true");
    }

    /** A link to somebody else is better evidence than the same email. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldKeepAnotherPersonInTheOtherRoleWhenBothHoldTheSameEmail(Place place) {
        Place other = place == Place.AUTHOR ? Place.COMMITTER : Place.AUTHOR;
        long commit = commit(ERASED, ERASED);
        long live = linkRole(commit, other, user(961_930_005L, "live"));
        long erased = linkRole(commit, place, user(ERASED_NATIVE_ID, "erased"));
        restrict();

        eraseLinked(erased);
        observed(ERASED, ERASED).storeEmailResolvedCommit(commits);
        observed(ERASED, ERASED).storePush(commits, false, 1);

        assertThat(new GitActorRows(jdbc).account(commit, other.name())).isEqualTo(live);
        assertThat(emailsOf(commit)).containsExactly(ERASED);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
    }

    /** Two empty emails say nothing about who is in the other role. */
    @ParameterizedTest
    @NullAndEmptySource
    void shouldNotMarkTheOtherRoleWhenNeitherHoldsAnEmail(@Nullable String email) {
        long commit = commit(email, email);
        long erased = linkRole(commit, Place.AUTHOR, user(ERASED_NATIVE_ID, "erased"));
        restrict();

        eraseLinked(erased);
        observed(email, email).storeEmailResolvedCommit(commits);

        assertThat(marksOf(commit)).isEqualTo("true true false");
    }

    /** A sync can store a contributor while an uncommitted erasure holds the commit, and must then see its mark. */
    @Test
    void shouldRefuseTheErasedAuthorsRowWhenItsInsertWaitsForTheErasure() throws Exception {
        long commit = commit(Place.AUTHOR);
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<?> insert = Objects.requireNonNull(new TransactionTemplate(transactions).execute(_ -> {
                commitErasure.markActors(commit, true, false, false);
                int erasurePid = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                Future<?> waiting = executor.submit(OrganizationJobs.capture(
                        () -> contributors.upsertContributor(commit, null, "AUTHOR", "Name", ERASED, 0)));
                // Ends once the insert waits for the erasure, or has already finished without it.
                await().atMost(Duration.ofSeconds(30)).until(() -> waiting.isDone() || isBlockedBy(erasurePid));
                return waiting;
            }));
            insert.get(30, TimeUnit.SECONDS);
        }

        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    /** A live person's own row stays writable on a commit that lost another person's part. */
    @Test
    void shouldStillStoreALinkedCoAuthorOfACommitWhoseMessageIsErased() {
        long commit = commit(Place.AUTHOR);
        long other = user(961_930_004L, "other");
        erase(commit, Place.AUTHOR);

        contributors.upsertContributor(commit, other, "CO_AUTHOR", "Other", "second@example.com", 2);
        contributors.upsertContributor(commit, null, "CO_AUTHOR", "Unknown", "unknown@example.com", 3);

        assertThat(emailsOf(commit))
                .contains("second@example.com")
                .as("nothing says who an unlinked co-author is, so they can be the erased person")
                .doesNotContain("unknown@example.com");
    }

    /** The mark of the commit deletes the contributor row, and the row takes its question along. */
    @Test
    void shouldLockTheQuestionsOfACommitBeforeAStepChangesIt() throws Exception {
        long commit = commit(Place.AUTHOR);
        long erased = link(commit, Place.AUTHOR);
        restrict();
        long question = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO git.account_question(repository_id,commit_id,actor_id,state,attempts)
                SELECT ?,commit_id,actor_id,'PENDING',0 FROM git.commit_actor
                WHERE commit_id = ? AND role = 'AUTHOR' RETURNING id
                """, Long.class, repository, commit));
        var correcting = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM git.account_question WHERE id = ? FOR UPDATE", question),
                () -> jdbc.queryForList("SELECT id FROM git.commit WHERE id = ? FOR NO KEY UPDATE", commit));

        var erasing = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> new TransactionTemplate(transactions).executeWithoutResult(status -> new Erasure(erased).run())));
        correcting.commitAfter(erasing);
        erasing.get(30, TimeUnit.SECONDS);

        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    /** Links the person to their place on the commit, and erases them as a request does. */
    private void erase(long commit, Place place) {
        long erased = link(commit, place);
        restrict();
        eraseLinked(erased);
    }

    private long link(long commit, Place place) {
        long erased = user(ERASED_NATIVE_ID, "erased");
        return linkRole(commit, place, erased);
    }

    private long linkRole(long commit, Place place, long user) {
        new GitActorRows(jdbc).link(commit, place.name(), user);
        return user;
    }

    private CommitObservation observed(@Nullable String authorEmail, @Nullable String committerEmail) {
        return new CommitObservation(
                repository,
                SHA,
                "Headline",
                "Body",
                AT,
                AT,
                new CommitObservation.Actor(null, authorEmail, "Author"),
                new CommitObservation.Actor(null, committerEmail, "Committer"));
    }

    /** A pushed commit with these emails and no linked account. */
    private long commit(@Nullable String authorEmail, @Nullable String committerEmail) {
        observed(authorEmail, committerEmail).storePush(commits, false, 1);
        return Objects.requireNonNull(
                commits.findByShaAndRepositoryId(SHA, repository).orElseThrow().getId());
    }

    /** Applies one provider answer to all the names with this email in the repository. */
    private void correct(String email, long user) {
        corrections.answer(repository, email, user, AT);
    }

    /** A sync that finds the person by the email of their stored profile. */
    private void storeFromStoredEmail(Place place, long user) {
        new CommitObservation(
                        repository,
                        SHA,
                        "Headline",
                        "Body",
                        AT,
                        AT,
                        place == Place.AUTHOR
                                ? new CommitObservation.Actor(user, ERASED)
                                : new CommitObservation.Actor(null, OTHER),
                        place == Place.COMMITTER
                                ? new CommitObservation.Actor(user, ERASED)
                                : new CommitObservation.Actor(null, OTHER))
                .storeEmailResolvedCommit(commits);
    }

    private boolean isBlockedBy(int holderPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT count(*) > 0 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                Boolean.class,
                holderPid));
    }

    private CommitDetailsPersister.Outcome capture(Place place) {
        return capture(place, _ -> null);
    }

    private CommitDetailsPersister.Outcome capture(Place place, Function<String, @Nullable Long> userIdByEmail) {
        var details = new CommitDetails(
                SHA,
                "Headline",
                "Body",
                "Author",
                place == Place.AUTHOR ? ERASED : OTHER,
                AT,
                "Committer",
                place == Place.COMMITTER ? ERASED : OTHER,
                AT,
                1,
                0,
                1,
                List.of(new CommitDetails.FileChange(
                        "secret-plan.md", CommitFileChange.ChangeType.ADDED, 1, 0, 1, null)),
                List.of(),
                "Headline");
        var origin =
                new CommitDetailsPersister.Origin(1L, DataSource.WEBHOOK, IdentityProviderType.GITHUB, userIdByEmail);
        return persister.persist(
                details, new RepositoryRef(repository, "commits-stay/erased", "main"), origin, EventSteps.untracked());
    }

    private List<@Nullable String> filesOf(long commit) {
        return jdbc.queryForList("SELECT filename FROM git.commit_file WHERE commit_id = ?", String.class, commit);
    }

    private void restrict() {
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                provider,
                Long.toString(ERASED_NATIVE_ID));
    }

    /**
     * Erases as a request does: every store selects first, and then each erases in its order. Each receipt counts all
     * that its store selected, also what the mark of a commit removed first.
     */
    private void eraseLinked(long user) {
        var erasure = new Erasure(user);
        addresses
                .onlyOf(erasure.scope)
                .forEach((server, emails) -> emails.forEach(email -> erasedAddresses.keep(server, email)));
        assertThat(erasure.run()).isEqualTo(erasure.selected());
    }

    /** The erasure of one person. It selects when it is created, so a test can write to the commit before it runs. */
    private final class Erasure {
        private final PersonScope scope;
        private final List<PersonDataContributor> stores;
        private final List<PersonDataSelection> selections;
        private int next;

        private Erasure(long user) {
            scope = new PersonScope(null, List.of(), List.of(user));
            stores = personDataSteps.of(catalog).stream()
                    .filter(store -> store.store().startsWith("git.commit")
                            || List.of("git.actor", "git.actor_account").contains(store.store()))
                    .sorted(Comparator.comparingInt(store -> TestDataOwner.position(store.store())))
                    .toList();
            selections = stores.stream().map(store -> store.select(scope)).toList();
        }

        /** Runs every step that did not run yet. Returns the receipt of each of them. */
        private Map<String, Long> run() {
            return runThrough(stores.getLast().store());
        }

        /** Runs the steps up to and including this store. The erasure then stops, until a later call goes on. */
        private Map<String, Long> runThrough(String last) {
            var receipts = new LinkedHashMap<String, Long>();
            while (!receipts.containsKey(last)) {
                var store = stores.get(next);
                long count = Objects.requireNonNull(new TransactionTemplate(transactions)
                        .execute(status -> store.erase(selections.get(next), scope)));
                receipts.put(store.store(), count);
                next++;
            }
            return receipts;
        }

        /** The number of rows that each store selected. */
        private Map<String, Long> selected() {
            var selected = new LinkedHashMap<String, Long>();
            for (int i = 0; i < stores.size(); i++) {
                selected.put(
                        stores.get(i).store(), (long) selections.get(i).rows().size());
            }
            return selected;
        }
    }

    private void readAgain(long commit, Place place) {
        var read = new CommitObservation(
                repository,
                SHA,
                "Headline",
                "Body",
                AT,
                AT,
                new CommitObservation.Actor(null, place == Place.AUTHOR ? ERASED : OTHER),
                new CommitObservation.Actor(null, place == Place.COMMITTER ? ERASED : OTHER));
        read.storeEmailResolvedCommit(commits);
        read.storeProviderCommit(commits, 1, 1, 1);
        read.storePush(commits, false, 1);
        read.storeGitCapture(commits, 1, 1, 1);
        commits.updateEnrichmentMetadata(commit, null, null, null, null, null, "Headline", "Body", null);
        storeContributors(commit, place);
    }

    /** A commit that a sync stored, in which the person takes one place. */
    private long commit(Place place) {
        new CommitObservation(
                        repository,
                        SHA,
                        "Headline",
                        "Body",
                        AT,
                        AT,
                        new CommitObservation.Actor(null, place == Place.AUTHOR ? ERASED : OTHER),
                        new CommitObservation.Actor(null, place == Place.COMMITTER ? ERASED : OTHER))
                .storeProviderCommit(commits, 1, 1, 1);
        long commit = Objects.requireNonNull(
                commits.findByShaAndRepositoryId(SHA, repository).orElseThrow().getId());
        storeContributors(commit, place);
        return commit;
    }

    private void storeContributors(long commit, Place place) {
        for (Place role : Place.values()) {
            if (role == Place.CO_AUTHOR && place != Place.CO_AUTHOR) continue;
            contributors.upsertContributor(commit, null, role.name(), "Name", role == place ? ERASED : OTHER, 0);
        }
    }

    private String textOf(long commit) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT message || ' ' || COALESCE(message_body, 'null') FROM git.commit WHERE id = ?",
                String.class,
                commit));
    }

    private String marksOf(long commit) {
        return new GitActorRows(jdbc).marksOf(commit);
    }

    private List<String> emailsOf(long commit) {
        return new GitActorRows(jdbc).emailsOf(commit);
    }

    private long user(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                login));
    }
}
