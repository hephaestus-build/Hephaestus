package de.tum.cit.aet.hephaestus.context.integrations.git.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestrictionService;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The provider names an erased account beside an email. The email then leaves every commit of that provider, with the
 * message and the file list of each commit that the person wrote or co-wrote. {@link CommitsStayErasedIntegrationTest}
 * protects that a mark keeps them away.
 */
class CommitErasureIntegrationTest extends BaseIntegrationTest {
    private static final long ERASED_NATIVE_ID = 961_930_003L;
    private static final String ERASED = "Erased@example.com";
    private static final String OTHER = "other@example.com";
    private static final Instant AT = Instant.parse("2026-01-03T10:11:12Z");

    /** Where a commit holds the person. */
    private enum Place {
        AUTHOR,
        COMMITTER,
        CO_AUTHOR;

        private String digit(int offset) {
            return Integer.toString(offset
                    + switch (this) {
                        case AUTHOR -> 0;
                        case COMMITTER -> 1;
                        case CO_AUTHOR -> 2;
                    });
        }

        private boolean wrote() {
            return this != COMMITTER;
        }
    }

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private GitActors contributors;

    @Autowired
    private CommitErasure erasure;

    @Autowired
    private CommitEmailErasure emails;

    @Autowired
    private ErasedAddresses erasedAddresses;

    @Autowired
    private IdentityRestrictionService restrictions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long provider;
    private long repository;
    private long secondRepository;
    private long other;

    @BeforeEach
    void anErasedPersonWithoutALink() {
        provider = newProvider();
        repository = repository(provider, 1);
        secondRepository = repository(provider, 2);
        other = user(provider, 961_930_004L, "other");
        restrict();
    }

    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldRemoveTheEmailWithWhatThePersonWroteAndNothingOfTheOtherPeople(Place place) {
        long commit = commit(repository, "a", place);
        long unrelated = commit(repository, "b", null);
        file(commit);
        file(unrelated);

        assertThat(erasure.removeIfErased(provider, ERASED_NATIVE_ID, ERASED.toLowerCase(Locale.ROOT)))
                .isTrue();

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(fixtureRows.queryForList(
                        "SELECT commit_id FROM git.commit_file WHERE commit_id IN (?, ?) ORDER BY commit_id",
                        Long.class,
                        commit,
                        unrelated))
                .isEqualTo(place.wrote() ? List.of(unrelated) : List.of(commit, unrelated));
        assertThat(emailsOf(commit))
                .as("the other people keep their emails")
                .hasSize(place == Place.CO_AUTHOR ? 2 : 1)
                .containsOnly(OTHER);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
    }

    @Test
    void shouldFindTheEmailInEveryRepositoryOfTheProviderAndLeaveOtherPeopleAndProvidersAlone() {
        long first = commit(repository, "a", Place.AUTHOR);
        long second = commit(secondRepository, "b", Place.COMMITTER);
        long untouched = commit(repository, "c", null);
        long elsewhere = commit(repository(newProvider(), 3), "d", Place.AUTHOR);

        erasure.removeIfErased(provider, ERASED_NATIVE_ID, ERASED);

        assertThat(emailsOf(first)).doesNotContain(ERASED);
        assertThat(emailsOf(second)).doesNotContain(ERASED);
        assertThat(marksOf(untouched)).isEqualTo("false false false");
        assertThat(textOf(untouched)).isEqualTo("Headline Body");
        assertThat(emailsOf(elsewhere))
                .as("the same email at another provider can be someone else's")
                .contains(ERASED);
    }

    @Test
    void shouldRemoveNothingWhenTheAccountIsNotErased() {
        long commit = commit(repository, "a", Place.AUTHOR);

        assertThat(erasure.removeIfErased(provider, 961_930_004L, ERASED)).isFalse();
        assertThat(erasure.removeIfErased(provider, null, ERASED)).isFalse();

        assertThat(emailsOf(commit)).contains(ERASED);
    }

    @Test
    void shouldKnowTheErasedPersonByTheirNoreplyAddressAlone() {
        String address = ERASED_NATIVE_ID + "+erased@users.noreply.github.com";
        long commit = commit(repository, "a", null);
        new GitActorRows(fixtureRows).address(commit, "AUTHOR", address);

        assertThat(erasure.removeIfErased(provider, null, address)).isTrue();

        assertThat(emailsOf(commit)).doesNotContain(address);
    }

    @Test
    void shouldTreatAGitHubNoreplyAddressAsAnOrdinaryAddressOnGitLab() {
        var host = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".example.test"));
        provider = Objects.requireNonNull(host.getId());
        restrict();
        String email = ERASED_NATIVE_ID + "+erased@users.noreply.github.com";

        assertThat(erasure.erasedAddress(provider, email)).isFalse();
        erasure.removeEmail(provider, email);
        assertThat(erasure.erasedAddress(provider, email)).isTrue();
    }

    @Test
    void shouldKnowTheEmailWithoutAnAccountOnceTheProviderNamedTheErasedAccountBesideIt() {
        commit(repository, "a", Place.AUTHOR);
        assertThat(erasure.removeIfErased(provider, null, ERASED)).isFalse();
        erasure.removeIfErased(provider, ERASED_NATIVE_ID, ERASED);
        long later = commit(secondRepository, "b", Place.AUTHOR);

        assertThat(erasure.removeIfErased(provider, null, ERASED.toUpperCase(Locale.ROOT)))
                .isTrue();

        assertThat(emailsOf(later)).containsOnly(OTHER);
        assertThat(textOf(later)).isEqualTo(" null");
        assertThat(erasure.removeIfErased(newProvider(), null, ERASED))
                .as("another provider")
                .isFalse();
        assertThat(fixtureRows.queryForList(
                        "SELECT provider_user_key || coalesce(active_request_id::text, '') FROM identity_restriction"
                                + " WHERE server_id = ? AND kind = 'ERASED_ADDRESS'",
                        String.class,
                        provider))
                .singleElement()
                .asString()
                .as("a hash and nothing else")
                .matches("~[A-Za-z0-9_-]{43}");
    }

    /** The provider can name the erased account beside an email that another person has too. */
    @Test
    void shouldNotKeepAnEmailThatAnotherPersonHasOnTheirProfile() {
        commit(repository, "a", Place.AUTHOR);
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, other);

        erasure.removeEmail(provider, ERASED);
        fixtureRows.update("UPDATE provider_user SET email = NULL WHERE id = ?", other);

        assertThat(erasure.removeIfErased(provider, null, ERASED)).isFalse();
    }

    /** An address can get a new owner, who can close their account at the provider too. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldLeaveTheCommitsOfANewOwnerOfTheAddress(Place place) {
        commit(repository, "a", Place.AUTHOR);
        erasure.removeEmail(provider, ERASED);
        // A raw replay alone cannot establish that the address changed hands.
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, other);
        long theirs = commit(repository, "b", place);
        link(theirs, place, other);
        fixtureRows.update("UPDATE provider_user SET email = NULL WHERE id = ?", other);
        long unlinked = commit(repository, "c", Place.AUTHOR);

        assertThat(erasure.removeIfErased(provider, null, ERASED)).isFalse();

        assertThat(emailsOf(theirs)).contains(ERASED);
        assertThat(emailsOf(unlinked)).contains(ERASED);
    }

    /** GitHub writes the first on each merge in its pages, so keeping it would empty the committer of all of them. */
    @ParameterizedTest
    @ValueSource(strings = {"noreply@github.com", "copilot@github.com", "codex@openai.com"})
    void shouldNotKeepAnAddressThatNamesNoPerson(String address) {
        erasure.removeEmail(provider, address);

        assertThat(erasure.erasedAddress(provider, address)).isFalse();
    }

    /** The stored email matched the wrong account before the provider named the right one. */
    @Test
    void shouldRemoveAWrongAuthorLinkWithItsErasedActor() {
        long commit = commit(repository, "a", Place.AUTHOR);
        link(commit, Place.AUTHOR, other);

        assertThat(erasure.removeEmail(provider, ERASED)).isEqualTo(1);

        assertThat(new GitActorRows(fixtureRows).account(commit, "AUTHOR")).isNull();
        assertThat(marksOf(commit)).isEqualTo("true true false");
        assertThat(fixtureRows.queryForList(
                        "SELECT actor_id FROM git.actor_account WHERE user_id=?", Long.class, other))
                .isEmpty();
    }

    /** Two people can share an email, or it can get a new owner. The provider names only one account beside it. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldLeaveACommitThatLinksAnotherPersonWhoHasTheEmailOnTheirProfile(Place place) {
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED.toLowerCase(Locale.ROOT), other);
        long theirs = commit(repository, "a", place);
        link(theirs, place, other);
        file(theirs);
        long unlinked = commit(repository, "b", place);
        long wronglyLinked = commit(repository, "c", place);
        link(wronglyLinked, place, user(provider, 961_930_005L, "third"));

        assertThat(erasure.removeIfErased(provider, ERASED_NATIVE_ID, ERASED)).isTrue();
        assertThat(new TransactionTemplate(transactionManager)
                        .<Integer>execute(status -> erasure.removeEmailFrom(theirs, provider, ERASED)))
                .isZero();

        assertThat(emailsOf(theirs)).contains(ERASED);
        assertThat(textOf(theirs)).isEqualTo("Headline Body");
        assertThat(marksOf(theirs)).isEqualTo("false false false");
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM git.commit_file WHERE commit_id = ?", Integer.class, theirs))
                .isEqualTo(1);
        assertThat(emailsOf(unlinked)).doesNotContain(ERASED);
        assertThat(emailsOf(wronglyLinked)).doesNotContain(ERASED);
    }

    /** The other person has the email on their profile, but the commit links them under another one. */
    @Test
    void shouldRemoveTheEmailFromACommitThatLinksItsOtherOwnerOnlyUnderAnotherEmail() {
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, other);
        long commit = commit(repository, "a", Place.AUTHOR);
        link(commit, Place.COMMITTER, other);

        erasure.removeEmail(provider, ERASED);

        assertThat(emailsOf(commit)).containsOnly(OTHER);
        assertThat(new GitActorRows(fixtureRows).account(commit, "COMMITTER")).isEqualTo(other);
    }

    /** An erasure step locks all commits of a person at once. A statement takes 65,535 parameters. */
    @Test
    void shouldLockMoreCommitsThanAStatementTakesParameters() {
        var many = LongStream.rangeClosed(1, 70_000).map(id -> -id).boxed().toList();

        assertThatCode(() -> new TransactionTemplate(transactionManager)
                        .executeWithoutResult(status -> erasure.lockForMarks(many)))
                .doesNotThrowAnyException();
    }

    /** GitHub can also name the erased account on the commit itself: it finds the account by the email. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldKeepAnotherPersonWhoHasTheEmailWhenTheProviderNamesTheErasedOneOnTheirCommit(Place place) {
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, other);
        long theirs = commit(repository, "a", place);
        link(theirs, place, other);
        long unlinked = commit(repository, "b", place);

        for (long commit : List.of(theirs, unlinked)) mark(commit, place == Place.AUTHOR, place == Place.COMMITTER);

        assertThat(marksOf(theirs)).isEqualTo("false false false");
        assertThat(emailsOf(theirs)).contains(ERASED);
        assertThat(emailsOf(unlinked)).doesNotContain(ERASED);
    }

    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldKeepBothPlacesOfAnEmailWhenOneOfThemLinksItsOtherOwner(Place linked) {
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, other);
        long commit = commit(repository, "a", Place.AUTHOR);
        new GitActorRows(fixtureRows).address(commit, "COMMITTER", ERASED);
        link(commit, linked, other);

        mark(commit, true, true);

        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(textOf(commit)).isEqualTo("Headline Body");
    }

    /** An empty email is nobody's, so it is no evidence that the commit is also another person's. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldRemoveTheErasedPersonFromACommitWhoseOtherPersonAlsoHasNoEmail(Place named) {
        fixtureRows.update("UPDATE provider_user SET email = '' WHERE id = ?", other);
        long commit = commit(repository, "a", null);
        new GitActorRows(fixtureRows).address(commit, "AUTHOR", "");
        new GitActorRows(fixtureRows).address(commit, "COMMITTER", "");
        link(commit, named == Place.AUTHOR ? Place.COMMITTER : Place.AUTHOR, other);

        mark(commit, named == Place.AUTHOR, named == Place.COMMITTER);

        assertThat(marksOf(commit)).isEqualTo(named == Place.AUTHOR ? "true true false" : "false false true");
    }

    /** A sync can link the other person while the erasure waits for the commit. */
    @Test
    void shouldLeaveACommitThatAnotherTransactionLinkedWhileTheErasureWaited() throws Exception {
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, other);
        long commit = commit(repository, "a", Place.AUTHOR);

        var held = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager), jdbc, () -> link(commit, Place.AUTHOR, other));
        var erased = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> erasure.removeEmail(provider, ERASED)));
        held.commitAfter(erased);
        erased.get(30, TimeUnit.SECONDS);

        assertThat(emailsOf(commit)).contains(ERASED);
        assertThat(textOf(commit)).isEqualTo("Headline Body");
    }

    /** The profile of the erased person can still hold the email while their erasure runs. */
    @Test
    void shouldNotTakeTheProfileOfTheErasedPersonForAnotherPersons() {
        long commit = commit(repository, "a", Place.AUTHOR);
        long person = user(provider, ERASED_NATIVE_ID, "erased");
        fixtureRows.update("DELETE FROM identity_restriction WHERE server_id = ?", provider);
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, person);
        link(commit, Place.AUTHOR, person);
        restrict();

        erasure.removeEmail(provider, ERASED);

        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    private void mark(long commit, boolean author, boolean committer) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> erasure.markActors(commit, author, false, committer));
    }

    private void link(long commit, Place place, long person) {
        new GitActorRows(fixtureRows).link(commit, place.name(), person);
    }

    @Test
    void shouldRefuseASecondAuthorAndAnActorFromAnotherRepository() {
        long first = commit(repository, "a", Place.AUTHOR);
        long second = commit(secondRepository, "b", Place.AUTHOR);
        assertThatThrownBy(() -> fixtureRows.update("""
                INSERT INTO git.commit_actor(repository_id,commit_id,actor_id,role,ordinal)
                SELECT repository_id,commit_id,actor_id,'AUTHOR',0 FROM git.commit_actor
                WHERE commit_id=? AND role='COMMITTER'
                """, first))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_commit_actor_role");
        assertThatThrownBy(() -> fixtureRows.update("""
                INSERT INTO git.commit_actor(repository_id,commit_id,actor_id,role,ordinal)
                SELECT ?,?,actor_id,'CO_AUTHOR',1 FROM git.commit_actor WHERE commit_id=? AND role='AUTHOR'
                """, repository, first, second))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_commit_actor_actor");
    }

    @Test
    void shouldRefuseToRestoreAnErasedActorsIdentityOrLinkTwoAccountsAtOnce() {
        long commit = commit(repository, "a", Place.AUTHOR);
        link(commit, Place.COMMITTER, other);
        assertThatThrownBy(() -> link(commit, Place.COMMITTER, other))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_actor_account_current");
        erasure.removeEmail(provider, ERASED);
        assertThatThrownBy(() -> fixtureRows.update("""
                UPDATE git.actor SET name='Gone' WHERE id IN
                    (SELECT actor_id FROM git.commit_actor WHERE commit_id=? AND role='AUTHOR')
                """, commit))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_actor_erased");
    }

    /** Two different names in the same repository keep their own accounts, even for the same address. */
    @Test
    void shouldKeepDistinctPeopleWithTheSameAddress() {
        long left = commit(repository, "a", Place.AUTHOR);
        long right = commit(repository, "b", Place.AUTHOR);
        fixtureRows.update("UPDATE provider_user SET email=? WHERE id=?", ERASED, other);
        link(right, Place.AUTHOR, other);
        erasure.removeEmail(provider, ERASED);
        assertThat(emailsOf(left)).doesNotContain(ERASED);
        assertThat(emailsOf(right)).contains(ERASED);
        assertThat(new GitActorRows(fixtureRows).account(right, "AUTHOR")).isEqualTo(other);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepAllRolesErasedBeforeTheHostAnswersAfterCaptureResyncAndPush(IdentityProviderType type) {
        var host = providers.saveAndFlush(new IdentityProvider(type, "https://" + UUID.randomUUID() + ".example.test"));
        provider = Objects.requireNonNull(host.getId());
        var original = StoredWorkFixtures.place(jdbc, host, "git/replay", 42, "PRIVATE");
        for (Place place : Place.values()) commit(original.id(), place.digit(0), place);
        var person = scope(profile(provider, ERASED_NATIVE_ID));
        var request = suppress(person);
        emails.removeUnlinked(person);
        release(request);

        for (Place place : Place.values()) {
            var fresh = replay(original.id(), place, 3);
            fresh.storeGitCapture(commits, 1, 1, 1);
            assertErased(fresh, place);
        }

        fixtureRows.update("DELETE FROM " + original.table() + " WHERE id = ?", original.id());
        long restored = StoredWorkFixtures.place(jdbc, host, "git/replay", 42, "PRIVATE")
                .id();
        for (Place place : Place.values()) {
            var sync = replay(restored, place, 0);
            if (type == IdentityProviderType.GITHUB) sync.storeProviderCommit(commits, 1, 1, 1);
            else sync.storeEmailResolvedCommit(commits);
            assertErased(sync, place);

            var push = replay(restored, place, 6);
            push.storePush(commits, false, 1);
            assertErased(push, place);
        }
    }

    @Test
    void shouldNotKeepNamesFromAPushWithoutAnAccountOrUsableAddress() {
        var push = new CommitObservation(
                repository,
                "9".repeat(40),
                "Headline",
                null,
                AT,
                AT,
                new CommitObservation.Actor(null, "[REDACTED]", "Gone"),
                new CommitObservation.Actor(null, null, "Gone"));
        push.storePush(commits, false, 1);

        assertThat(fixtureRows.queryForList(
                        "SELECT name FROM git.actor WHERE repository_id=? AND name='Gone'", String.class, repository))
                .isEmpty();
    }

    private CommitObservation replay(long id, Place place, int offset) {
        String email = ERASED.toUpperCase(Locale.ROOT);
        return new CommitObservation(
                id,
                place.digit(offset).repeat(40),
                "Headline",
                place == Place.CO_AUTHOR ? "Body\nCo-authored-by: Gone <" + email + ">" : "Body",
                AT,
                AT,
                new CommitObservation.Actor(
                        null, place == Place.AUTHOR ? email : OTHER, place == Place.AUTHOR ? "Gone" : "Other"),
                new CommitObservation.Actor(
                        null, place == Place.COMMITTER ? email : OTHER, place == Place.COMMITTER ? "Gone" : "Other"));
    }

    private void assertErased(CommitObservation observation, Place place) {
        var stored = commits.findByShaAndRepositoryId(observation.sha(), observation.repositoryId())
                .orElseThrow();
        long id = Objects.requireNonNull(stored.getId());
        assertThat(emailsOf(id)).as("before another observation").containsOnly(OTHER);
        contributors.upsertContributor(id, null, place.name(), "Gone", ERASED, place == Place.CO_AUTHOR ? 1 : 0);
        assertThat(emailsOf(id)).as(place.name()).containsOnly(OTHER);
        assertThat(textOf(id)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(fixtureRows.queryForList(
                        "SELECT a.name FROM git.actor a JOIN git.commit_actor ca ON ca.actor_id=a.id WHERE ca.commit_id=?",
                        String.class,
                        id))
                .doesNotContain("Gone");
        assertThat(fixtureRows.queryForList("""
                SELECT id FROM git.actor WHERE repository_id=? AND (name='Gone' OR lower(email)=lower(?))
                """, Long.class, observation.repositoryId(), ERASED))
                .isEmpty();
    }

    /** More commits than one transaction takes, and the one that a caller keeps for its own transaction. */
    @Test
    void shouldReachEveryCommitInBatchesExceptTheOneThatTheCallerKeeps() {
        fixtureRows.update("""
                WITH commits AS (
                    INSERT INTO git.commit(sha, message, authored_at, committed_at, additions, deletions, changed_files, repository_id)
                    SELECT lpad(n::text, 40, '0'), 'Headline', now(), now(), 0, 0, 0, ? FROM generate_series(1, ?) n
                    RETURNING id, repository_id, sha
                ), actors AS (
                    INSERT INTO git.actor(repository_id,server_id,name,email)
                    SELECT r.id, r.server_id, c.sha, ? FROM commits c JOIN git.repository r ON r.id=c.repository_id
                    RETURNING id, name
                )
                INSERT INTO git.commit_actor(repository_id,commit_id,actor_id,role,ordinal)
                SELECT c.repository_id,c.id,a.id,'AUTHOR',0 FROM commits c JOIN actors a ON a.name=c.sha
                """, repository, CommitEmailErasure.BATCH_SIZE + 2, ERASED);
        long kept = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT min(id) FROM git.commit WHERE repository_id = ?", Long.class, repository));

        erasure.removeEmailExcept(provider, ERASED, kept);

        assertThat(fixtureRows.queryForList(
                        "SELECT ca.commit_id FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.repository_id=? AND a.email IS NOT NULL",
                        Long.class,
                        repository))
                .containsExactly(kept);
    }

    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldRemoveTheAddressOfAPersonWhereItLinksNobodyAndKeepTheLinksForTheSteps(Place place) {
        long person = user(provider, ERASED_NATIVE_ID, "erased");
        long linked = commit(repository, "a", place);
        // The database refuses a link to an erased person, so this one is from before the erasure.
        fixtureRows.update("DELETE FROM identity_restriction WHERE server_id = ? AND kind = 'ERASED'", provider);
        link(linked, place, person);
        restrict();
        long unlinked = commit(secondRepository, "b", place);
        keepForARunningErasure();
        long unrelated = commit(repository, "c", null);

        emails.removeUnlinked(scope(person));

        assertThat(emailsOf(unlinked)).containsOnly(OTHER);
        assertThat(textOf(unlinked)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(emailsOf(linked)).as("a step of the erasure clears the link").contains(ERASED);
        assertThat(marksOf(linked)).isEqualTo("false false false");
        assertThat(marksOf(unrelated)).isEqualTo("false false false");
    }

    /** The address of another erased person can have a new owner by now, whom only the provider knows. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveTheAddressThatAnotherErasureKept(boolean running) {
        long unlinked = commit(repository, "a", Place.AUTHOR);
        keepForARunningErasure();
        UUID another = request();
        fixtureRows.update(
                "UPDATE identity_restriction SET active_request_id = ? WHERE server_id = ? AND kind = 'ERASED_ADDRESS'",
                running ? another : null,
                provider);

        // The other erasure owns this identity, which the scope of an erasure can hold for the same person of a team.
        fixtureRows.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind,active_request_id)"
                        + " VALUES (?,?,'member','team','ERASED',?)",
                UUID.randomUUID(),
                provider,
                another);
        long person = user(provider, ERASED_NATIVE_ID, "erased");

        emails.removeUnlinked(new PersonScope(
                null,
                List.of(
                        new PersonIdentity(provider, Long.toString(ERASED_NATIVE_ID), null),
                        new PersonIdentity(provider, "member", "team")),
                List.of(person)));

        assertThat(emailsOf(unlinked)).contains(ERASED);
    }

    /** Servers cannot speak for each other, so each erasure removes the address at its own server. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveTheAddressAtTheServerOfEachErasure(boolean anotherErasure) {
        long otherServer = otherInstallation();
        long here = commit(repository, "a", Place.AUTHOR);
        long there = commit(repository(otherServer, 3), "b", Place.AUTHOR);
        PersonScope person = scope(profile(provider, ERASED_NATIVE_ID));
        UUID request = suppress(person);
        if (anotherErasure) {
            long nativeId = ERASED_NATIVE_ID + 5;
            var second = new PersonScope(
                    null,
                    List.of(new PersonIdentity(otherServer, Long.toString(nativeId), null)),
                    List.of(profile(otherServer, nativeId)));
            UUID secondRequest = suppress(second);
            emails.removeUnlinked(second);
            assertThat(emailsOf(here))
                    .as("the first erasure still owns this row")
                    .contains(ERASED);
            release(secondRequest);
        }

        emails.removeUnlinked(person);
        release(request);

        assertThat(emailsOf(here)).containsOnly(OTHER);
        if (anotherErasure) assertThat(emailsOf(there)).containsOnly(OTHER);
        else
            assertThat(emailsOf(there))
                    .as("nobody is erased at the other server")
                    .contains(ERASED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveTheAddressWhenAPersonAtAnotherServerHasItToo(boolean onTheirProfile) {
        PersonScope person = scope(profile(provider, ERASED_NATIVE_ID));
        long unlinked = commit(repository, "a", Place.AUTHOR);
        suppress(person);
        long alias = otherInstallation();
        if (onTheirProfile) profile(alias, ERASED_NATIVE_ID + 5);
        else {
            long another = commit(repository(alias, 3), "b", Place.AUTHOR);
            link(another, Place.AUTHOR, user(alias, ERASED_NATIVE_ID + 5, "live"));
        }

        emails.removeUnlinked(person);

        assertThat(emailsOf(unlinked)).containsOnly(OTHER);
    }

    /** The profile of a person who is not erased yet: the database keeps no email for an erased one. */
    private long profile(long serverId, long nativeId) {
        fixtureRows.update(
                "DELETE FROM identity_restriction WHERE server_id = ? AND provider_user_key = ? AND kind = 'ERASED'",
                serverId,
                Long.toString(nativeId));
        long person = user(serverId, nativeId, "erased-" + nativeId);
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, person);
        return person;
    }

    private UUID suppress(PersonScope person) {
        UUID request = request();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> restrictions.suppress(person, request, false, false, List.of()));
        return request;
    }

    private void release(UUID request) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> restrictions.release(request));
    }

    private UUID request() {
        UUID request = UUID.randomUUID();
        new SchemaRowSeeder(fixtureRows).insert("person_data_request", Map.of("id", request, "state", "ERASING"));
        return request;
    }

    private void keepForARunningErasure() {
        erasedAddresses.keep(provider, ERASED);
        fixtureRows.update(
                "UPDATE identity_restriction SET active_request_id = ? WHERE server_id = ?", request(), provider);
    }

    @Test
    void shouldLeaveAnUnlinkedAddressThatAnotherPersonHasToo() {
        long unlinked = commit(repository, "a", Place.AUTHOR);
        keepForARunningErasure();
        fixtureRows.update("UPDATE provider_user SET email = ? WHERE id = ?", ERASED, other);

        emails.removeUnlinked(scope(user(provider, ERASED_NATIVE_ID, "erased")));

        assertThat(emailsOf(unlinked)).contains(ERASED);
        assertThat(marksOf(unlinked)).isEqualTo("false false false");
    }

    private PersonScope scope(long person) {
        return new PersonScope(
                null, List.of(new PersonIdentity(provider, Long.toString(ERASED_NATIVE_ID), null)), List.of(person));
    }

    /** An enrichment that stores a contributor while the erasure runs must not leave the row behind. */
    @Test
    void shouldRemoveAContributorThatAnotherTransactionStoredWhileTheErasureWaited() throws Exception {
        long commit = commit(repository, "a", Place.COMMITTER);
        var writer = new TransactionTemplate(transactionManager);

        // Only this row says that the person co-wrote the message.
        var held = HeldTransaction.holdIn(
                writer, jdbc, () -> contributors.upsertContributor(commit, null, "CO_AUTHOR", "Erased", ERASED, 1));
        var erased = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> erasure.removeEmail(provider, ERASED)));
        held.commitAfter(erased);
        erased.get(30, TimeUnit.SECONDS);

        assertThat(emailsOf(commit)).containsOnly(OTHER);
        assertThat(textOf(commit)).isEqualTo(" null");
    }

    private void restrict() {
        fixtureRows.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                provider,
                Long.toString(ERASED_NATIVE_ID));
    }

    /** A commit of {@code OTHER}, in which the erased person takes one place. */
    private long commit(long repositoryId, String sha, @Nullable Place place) {
        new CommitObservation(
                        repositoryId,
                        sha.repeat(40),
                        "Headline",
                        "Body",
                        AT,
                        AT,
                        new CommitObservation.Actor(null, place == Place.AUTHOR ? ERASED : OTHER, "Author " + sha),
                        new CommitObservation.Actor(
                                null, place == Place.COMMITTER ? ERASED : OTHER, "Committer " + sha))
                .storeGitCapture(commits, 1, 1, 1);
        long commit = Objects.requireNonNull(commits.findByShaAndRepositoryId(sha.repeat(40), repositoryId)
                .orElseThrow()
                .getId());
        storeContributors(commit, place);
        return commit;
    }

    private void storeContributors(long commit, @Nullable Place place) {
        for (Place role : Place.values()) {
            if (role == Place.CO_AUTHOR && place != Place.CO_AUTHOR) continue;
            contributors.upsertContributor(
                    commit, null, role.name(), role.name() + commit, role == place ? ERASED : OTHER, 0);
        }
    }

    private void file(long commit) {
        fixtureRows.update(
                "INSERT INTO git.commit_file(commit_id,filename,change_type,additions,deletions,changes)"
                        + " VALUES (?,'secret-plan.md','ADDED',1,0,1)",
                commit);
    }

    private String textOf(long commit) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT message || ' ' || COALESCE(message_body, 'null') FROM git.commit WHERE id = ?",
                String.class,
                commit));
    }

    private String marksOf(long commit) {
        return new GitActorRows(fixtureRows).marksOf(commit);
    }

    private List<String> emailsOf(long commit) {
        return new GitActorRows(fixtureRows).emailsOf(commit);
    }

    /** Each test has a provider of its own, so the erasure reaches only the commits of that test. */
    private long otherInstallation() {
        String url = fixtureRows.queryForObject(
                "SELECT server_url FROM integration_server WHERE id = ?", String.class, provider);
        return Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, url + ":443/other"))
                .getId());
    }

    private long newProvider() {
        return Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(
                        IdentityProviderType.GITHUB, "https://commit-erasure-" + UUID.randomUUID() + ".example.test"))
                .getId());
    }

    private long repository(long serverId, int number) {
        var origin = providers.findById(serverId).orElseThrow();
        return StoredWorkFixtures.place(jdbc, origin, "commit-erasure/" + number, 961_930_100L + number, "PUBLIC")
                .id();
    }

    private long user(long serverId, long nativeId, String login) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                serverId,
                login));
    }
}
