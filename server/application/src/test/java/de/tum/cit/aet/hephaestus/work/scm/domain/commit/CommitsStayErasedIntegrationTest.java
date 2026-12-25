package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityChangeRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityResolutionService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.privacy.ScmPersonDataCatalog;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
    private static final Instant AT = Instant.parse("2026-01-03T10:11:12Z");

    private final long erasedNativeId = Unique.id();
    private final String erasedEmail = Unique.name("Erased") + "@example.com";
    private final String otherEmail = Unique.name("other") + "@example.com";
    private final String sha = String.format("%040x", Unique.id());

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
    private CommitContributorRepository contributors;

    @Autowired
    private CommitDetailsPersister persister;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ScmPersonDataCatalog catalog;

    @Autowired
    private CommitIdentityChangeRepository corrections;

    @Autowired
    private CommitIdentityResolutionService answers;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private long provider;
    private long repository;

    @BeforeEach
    void aRepository() {
        provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        repository = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                  html_url,pushed_at,visibility)
                VALUES (?,?,'repo',?,false,false,false,'https://example.com/repo',now(),
                  'PUBLIC')
                RETURNING id
                """, Long.class, Unique.id(), provider, Unique.name("commits-stay") + "/erased"));
    }

    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldKeepAnErasedPersonsPartRemovedWhenASyncAPushAndACloneReadTheCommitAgain(Place place) {
        long commit = commit(place);
        erase(commit, place);

        readAgain(commit, place);

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(emailsOf(commit)).as("the other people keep their emails").containsOnly(otherEmail);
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

        commits.markErased(commit, place == Place.AUTHOR, place == Place.CO_AUTHOR, place == Place.COMMITTER);

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(filesOf(commit)).isEqualTo(place.wrote() ? List.of() : List.of("secret-plan.md"));
        // An unlinked co-author who is already stored stays: nothing says which co-author the provider named.
        if (place != Place.CO_AUTHOR) assertThat(emailsOf(commit)).containsOnly(otherEmail);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
    }

    /** GitLab links an email with other capitals on the contributor row, but not on the commit itself. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldKeepAnErasedPersonsPartRemovedWhenOnlyTheirContributorRowNamedThem(Place place) {
        long commit = commit(place);
        long erased = user(erasedNativeId, "erased");
        linkContributor(commit, erased);
        restrict();
        eraseLinked(erased);

        readAgain(commit, place);

        assertThat(emailsOf(commit)).containsOnly(otherEmail);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
    }

    /** The contributor row can name another person than the commit, whose own link and email then stay. */
    @Test
    void shouldKeepTheLiveAuthorOfACommitWhoseContributorRowNamesTheErasedPerson() {
        long commit = commit(Place.AUTHOR);
        long live = user(Unique.id(), "live");
        jdbc.update("UPDATE git_commit SET author_id = ?, author_email = ? WHERE id = ?", live, otherEmail, commit);
        long erased = user(erasedNativeId, "erased");
        linkContributor(commit, erased);
        restrict();

        eraseLinked(erased);

        assertThat(jdbc.queryForObject("SELECT author_id FROM git_commit WHERE id = ?", Long.class, commit))
                .isEqualTo(live);
        assertThat(marksOf(commit)).isEqualTo("true false false");
        assertThat(emailsOf(commit)).containsOnly(otherEmail);
    }

    /** The contributor row and the commit can hold different emails. The other one belongs to somebody else. */
    @Test
    void shouldKeepAnotherPersonsEmailOnACommitWhoseContributorRowNamesTheErasedPerson() {
        long commit = commit(Place.COMMITTER);
        jdbc.update("UPDATE git_commit SET committer_email = ? WHERE id = ?", otherEmail, commit);
        long erased = user(erasedNativeId, "erased");
        linkContributor(commit, erased);
        restrict();

        eraseLinked(erased);

        assertThat(jdbc.queryForObject("SELECT committer_email FROM git_commit WHERE id = ?", String.class, commit))
                .isEqualTo(otherEmail);
        assertThat(marksOf(commit)).isEqualTo("false false false");
    }

    /**
     * A link that a race or an earlier release left: the next write to the commit also removes the stored file list.
     */
    @Test
    void shouldRemoveTheFileListWhenACommitThatStillNamesAnErasedAuthorIsWrittenAgain() {
        long commit = commit(Place.AUTHOR);
        assertThat(capture(Place.AUTHOR)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        long erased = user(erasedNativeId, "erased");
        jdbc.update("UPDATE git_commit SET author_id = ? WHERE id = ?", erased, commit);
        restrict();

        readAgain(commit, Place.AUTHOR);

        assertThat(filesOf(commit)).isEmpty();
        assertThat(marksOf(commit)).isEqualTo("true true false");
    }

    /** The capture's own write sets the mark, so a capture that asked for the mark before it would store the files. */
    @Test
    void shouldStoreNoFileListWhenTheCaptureItselfNamesTheErasedAuthor() {
        long commit = commit(Place.AUTHOR);
        long erased = user(erasedNativeId, "erased");
        restrict();

        assertThat(capture(Place.AUTHOR, email -> erasedEmail.equals(email) ? erased : null))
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
        correct(otherEmail, user(Unique.id(), "colleague"));
        long erased = link(commit, place);
        restrict();
        var erasure = new Erasure(erased);
        var emails = emailsOf(commit);
        long live = user(Unique.id(), "live");
        correct(erasedEmail, live);

        assertThat(erasure.run().values())
                .as("nothing is erased, so no receipt counts a row")
                .containsOnly(0L);

        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(filesOf(commit)).containsExactly("secret-plan.md");
        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(emailsOf(commit)).containsExactlyInAnyOrderElementsOf(emails);
        assertThat(jdbc.queryForList(
                        "SELECT user_id FROM commit_contributor WHERE commit_id = ? AND email = ?",
                        Long.class,
                        commit,
                        erasedEmail))
                .containsExactly(live);
    }

    /** The correction moves one role at a time, so the first move finds the other link still at the erased person. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepBothRolesWhenACorrectionMovesThemWhileTheErasureWaits(boolean oneEmail) {
        String committerEmail = oneEmail ? erasedEmail : "work." + erasedEmail;
        long commit = commit(Place.AUTHOR);
        assertThat(capture(Place.AUTHOR)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        long erased = link(commit, Place.AUTHOR);
        jdbc.update(
                "UPDATE git_commit SET committer_id = ?, committer_email = ? WHERE id = ?",
                erased,
                committerEmail,
                commit);
        jdbc.update(
                "UPDATE commit_contributor SET user_id = ?, email = ? WHERE commit_id = ? AND role = 'COMMITTER'",
                erased,
                committerEmail,
                commit);
        restrict();
        var erasure = new Erasure(erased);
        long live = user(Unique.id(), "live");
        correct(committerEmail, live);
        correct(erasedEmail, live);

        erasure.run();

        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(filesOf(commit)).containsExactly("secret-plan.md");
        assertThat(emailsOf(commit))
                .containsExactlyInAnyOrder(erasedEmail, committerEmail, erasedEmail, committerEmail);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM git_commit WHERE id = ? AND author_id = ? AND committer_id = ?",
                        Long.class,
                        commit,
                        live,
                        live))
                .isEqualTo(1L);
        assertThat(jdbc.queryForList("SELECT user_id FROM commit_contributor WHERE commit_id = ?", Long.class, commit))
                .containsExactly(live, live);
    }

    /** An old wrong match can link the commit to the erased person, while the provider named somebody else. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldKeepTheContributorRowOfAnotherPersonInAnErasedRole(Place place) {
        long commit = commit(place);
        long erased = link(commit, place);
        String liveEmail = Unique.name("live") + "@example.com";
        long live = user(Unique.id(), "live");
        linkContributor(commit, live);
        restrict();

        eraseLinked(erased);
        contributors.upsertContributor(commit, live, place.name(), "Live", liveEmail, 0);
        contributors.upsertContributor(
                commit, null, place.name(), "Unknown", Unique.name("unknown") + "@example.com", 0);

        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
        assertThat(jdbc.queryForList(
                        "SELECT email FROM commit_contributor WHERE commit_id = ? AND role = ?",
                        String.class,
                        commit,
                        place.name()))
                .as("the row that the other person had, and a later one")
                .containsExactlyInAnyOrder(erasedEmail, liveEmail);
    }

    /** The provider's answer moves the author or the committer. The erased person can still be the signer. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldRemoveTheSignerLoginWhenACorrectionMovesTheCommitWhileTheErasureWaits(Place place) {
        long commit = commit(place);
        long erased = link(commit, place);
        signedBy(commit, erased);
        restrict();
        var erasure = new Erasure(erased);
        long live = user(Unique.id(), "live");
        correct(erasedEmail, live);

        erasure.run();

        assertThat(jdbc.queryForObject(
                        "SELECT signature_signer_login FROM git_commit WHERE id = ?", String.class, commit))
                .isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT COALESCE(author_id, committer_id) FROM git_commit WHERE id = ?", Long.class, commit))
                .as("the commit stays with the person that the provider named")
                .isEqualTo(live);
    }

    @Test
    void shouldKeepTheSignerLoginOfThePersonWhomACorrectionNamesWhileTheErasureWaits() {
        long commit = commit(Place.AUTHOR);
        long erased = link(commit, Place.AUTHOR);
        long live = user(Unique.id(), "live");
        String signer = signedBy(commit, live);
        restrict();
        var erasure = new Erasure(erased);
        correct(erasedEmail, live);

        erasure.run();

        assertThat(jdbc.queryForObject(
                        "SELECT signature_signer_login FROM git_commit WHERE id = ?", String.class, commit))
                .isEqualTo(signer);
    }

    /** The erasure stops after it decided that the text stays, and the co-author's link is cleared before it goes on. */
    @Test
    void shouldKeepTheFileListWithTheMessageWhenALinkIsClearedWhileTheErasureIsStopped() {
        long commit = commit(Place.CO_AUTHOR);
        assertThat(capture(Place.CO_AUTHOR)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        correct(otherEmail, user(Unique.id(), "colleague"));
        long erased = link(commit, Place.CO_AUTHOR);
        restrict();
        var erasure = new Erasure(erased);
        correct(erasedEmail, user(Unique.id(), "live"));
        erasure.runThrough("git_commit_authored_content");
        correct(erasedEmail, 0);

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
        correct(otherEmail, user(Unique.id(), "colleague"));
        long erased = link(commit, place);
        restrict();
        var erasure = new Erasure(erased);
        correct(erasedEmail, 0);

        erasure.run();

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(filesOf(commit)).isEqualTo(place.wrote() ? List.of() : List.of("secret-plan.md"));
        assertThat(emailsOf(commit)).containsOnly(otherEmail);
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
        long live = user(Unique.id(), "live");
        String column = place == Place.AUTHOR ? "author_id" : "committer_id";
        jdbc.update("UPDATE git_commit SET " + column + " = ? WHERE id = ?", live, commit);
        long erased = user(erasedNativeId, "erased");
        restrict();

        storeFromStoredEmail(place, erased);
        assertThat(textOf(commit)).as("before a Git capture").isEqualTo("Headline Body");
        assertThat(capture(place, email -> erasedEmail.equals(email) ? erased : null))
                .isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(jdbc.queryForObject("SELECT " + column + " FROM git_commit WHERE id = ?", Long.class, commit))
                .isEqualTo(live);
        assertThat(marksOf(commit)).isEqualTo("false false false");
        assertThat(textOf(commit)).isEqualTo("Headline Body");
        assertThat(filesOf(commit)).containsExactly("secret-plan.md");
        assertThat(emailsOf(commit)).contains(erasedEmail);
    }

    /** Only the first Git capture brings the complete message, so a commit that takes no mark must get it then. */
    @Test
    void shouldStoreTheMessageOfAnotherAuthorWhenAStoredEmailNamesTheErasedPerson() {
        long commit = commit(Place.AUTHOR);
        long live = user(Unique.id(), "live");
        jdbc.update(
                "UPDATE git_commit SET author_id = ?, message = '', message_body = NULL WHERE id = ?", live, commit);
        long erased = user(erasedNativeId, "erased");
        restrict();

        assertThat(capture(Place.AUTHOR, email -> erasedEmail.equals(email) ? erased : null))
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
        long erased = user(erasedNativeId, "erased");
        restrict();

        storeFromStoredEmail(place, erased);

        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
        assertThat(emailsOf(commit)).containsOnly(otherEmail);
    }

    /** The row of an erased role stays while it names another person. Without that link, it can be the erased one's. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldRemoveTheContributorRowOfAnErasedRoleWhenTheProviderNamesNoAccountForItsEmail(Place place) {
        long commit = commit(place);
        long erased = link(commit, place);
        linkContributor(commit, user(Unique.id(), "live"));
        restrict();
        eraseLinked(erased);
        assertThat(emailsOf(commit)).contains(erasedEmail);
        long later = laterCommitOf(erasedEmail);
        contributors.upsertContributor(later, null, place.name(), "Name", erasedEmail, 0);
        long question = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO commit_identity_resolution(repository_id,commit_id,source,state,attempts)"
                        + " VALUES (?,?,'AUTHOR','PENDING',0) RETURNING id",
                Long.class,
                repository,
                later));

        answers.apply(question, repository, provider, erasedEmail, new Answer.NoAccount());

        assertThat(emailsOf(commit)).containsOnly(otherEmail);
        assertThat(emailsOf(later))
                .as("a commit without a mark keeps its row")
                .containsExactly(erasedEmail, erasedEmail);
    }

    /** A GitLab push names only the author, so the sync after the erasure is the first to bring the committer. */
    @ParameterizedTest
    @EnumSource(
            value = Place.class,
            names = {"AUTHOR", "COMMITTER"})
    void shouldStoreNoEmailInTheOtherRoleWhenALaterSyncBringsTheSameOne(Place place) {
        long commit = commit(place == Place.AUTHOR ? erasedEmail : null, place == Place.COMMITTER ? erasedEmail : null);
        contributors.upsertContributor(commit, null, place.name(), "Name", erasedEmail, 0);
        erase(commit, place);

        observed(erasedEmail, erasedEmail.toLowerCase(Locale.ROOT)).storeEmailResolvedCommit(commits);
        contributors.upsertContributor(commit, null, "AUTHOR", "Name", erasedEmail, 0);
        contributors.upsertContributor(commit, null, "COMMITTER", "Name", erasedEmail, 0);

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
        long commit = commit(erasedEmail, erasedEmail);
        contributors.upsertContributor(commit, null, "AUTHOR", "Name", erasedEmail, 0);
        contributors.upsertContributor(commit, null, "COMMITTER", "Name", erasedEmail, 0);
        long erased = linkRole(commit, place, user(erasedNativeId, "erased"));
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
        long commit = commit(erasedEmail, erasedEmail);
        long live = linkRole(commit, other, user(Unique.id(), "live"));
        long erased = linkRole(commit, place, user(erasedNativeId, "erased"));
        restrict();

        eraseLinked(erased);
        observed(erasedEmail, erasedEmail).storeEmailResolvedCommit(commits);
        observed(erasedEmail, erasedEmail).storePush(commits, false, 1);

        String role = other == Place.AUTHOR ? "author" : "committer";
        assertThat(jdbc.queryForMap(
                        "SELECT " + role + "_id AS id, " + role + "_email AS email FROM git_commit WHERE id = ?",
                        commit))
                .containsEntry("id", live)
                .containsEntry("email", erasedEmail);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
    }

    /** Two empty emails say nothing about who is in the other role. */
    @ParameterizedTest
    @NullAndEmptySource
    void shouldNotMarkTheOtherRoleWhenNeitherHoldsAnEmail(@Nullable String email) {
        long commit = commit(email, email);
        long erased = linkRole(commit, Place.AUTHOR, user(erasedNativeId, "erased"));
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
                commits.markErased(commit, true, false, false);
                int erasurePid = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                Future<?> waiting = executor.submit(
                        () -> contributors.upsertContributor(commit, null, "AUTHOR", "Name", erasedEmail, 0));
                // Ends once the insert waits for the erasure, or has already finished without it.
                await().atMost(Duration.ofSeconds(30)).until(() -> waiting.isDone() || isBlockedBy(erasurePid));
                return waiting;
            }));
            insert.get(30, TimeUnit.SECONDS);
        }

        assertThat(emailsOf(commit)).containsOnly(otherEmail);
    }

    /** A live person's own row stays writable on a commit that lost another person's part. */
    @Test
    void shouldStillStoreALinkedCoAuthorOfACommitWhoseMessageIsErased() {
        long commit = commit(Place.AUTHOR);
        String secondEmail = Unique.name("second") + "@example.com";
        String unknownEmail = Unique.name("unknown") + "@example.com";
        long other = user(Unique.id(), "other");
        erase(commit, Place.AUTHOR);

        contributors.upsertContributor(commit, other, "CO_AUTHOR", "Other", secondEmail, 2);
        contributors.upsertContributor(commit, null, "CO_AUTHOR", "Unknown", unknownEmail, 3);

        assertThat(emailsOf(commit))
                .contains(secondEmail)
                .as("nothing says who an unlinked co-author is, so they can be the erased person")
                .doesNotContain(unknownEmail);
    }

    /** Links the person to their place on the commit, and erases them as a request does. */
    private void erase(long commit, Place place) {
        long erased = link(commit, place);
        restrict();
        eraseLinked(erased);
    }

    private long link(long commit, Place place) {
        long erased = user(erasedNativeId, "erased");
        switch (place) {
            case AUTHOR -> jdbc.update("UPDATE git_commit SET author_id = ? WHERE id = ?", erased, commit);
            case COMMITTER -> jdbc.update("UPDATE git_commit SET committer_id = ? WHERE id = ?", erased, commit);
            case CO_AUTHOR -> {}
        }
        linkContributor(commit, erased);
        return erased;
    }

    /** Links one role of the commit and its contributor row, and leaves the other role alone. */
    private long linkRole(long commit, Place place, long user) {
        String column = place == Place.AUTHOR ? "author_id" : "committer_id";
        jdbc.update("UPDATE git_commit SET " + column + " = ? WHERE id = ?", user, commit);
        jdbc.update(
                "UPDATE commit_contributor SET user_id = ? WHERE commit_id = ? AND role = ?",
                user,
                commit,
                place.name());
        return user;
    }

    private CommitObservation observed(@Nullable String authorEmail, @Nullable String committerEmail) {
        return new CommitObservation(
                repository,
                sha,
                "Headline",
                "Body",
                null,
                AT,
                AT,
                new CommitObservation.Actor(null, authorEmail),
                new CommitObservation.Actor(null, committerEmail));
    }

    /** A pushed commit with these emails and no contributor row. */
    private long commit(@Nullable String authorEmail, @Nullable String committerEmail) {
        observed(authorEmail, committerEmail).storePush(commits, false, 1);
        return Objects.requireNonNull(
                commits.findByShaAndRepositoryId(sha, repository).orElseThrow().getId());
    }

    /** Another commit of the repository, whose only email is this author's. */
    private long laterCommitOf(String authorEmail) {
        String sha = "b".repeat(40);
        new CommitObservation(
                        repository,
                        sha,
                        "Later",
                        null,
                        null,
                        AT,
                        AT,
                        new CommitObservation.Actor(null, authorEmail),
                        new CommitObservation.Actor(null, null))
                .storePush(commits, false, 1);
        return Objects.requireNonNull(
                commits.findByShaAndRepositoryId(sha, repository).orElseThrow().getId());
    }

    /** Moves every link of an email in the repository, as the provider's answer does. The user 0 clears it. */
    private void correct(String email, long user) {
        corrections.changeAuthors(repository, email, user, "resolved", AT);
        corrections.changeCommitters(repository, email, user, "resolved", AT);
        corrections.changeContributors(repository, email, user, "resolved", AT);
    }

    /** A sync that finds the person by the email of their stored profile. */
    private void storeFromStoredEmail(Place place, long user) {
        new CommitObservation(
                        repository,
                        sha,
                        "Headline",
                        "Body",
                        null,
                        AT,
                        AT,
                        place == Place.AUTHOR
                                ? new CommitObservation.Actor(user, erasedEmail)
                                : new CommitObservation.Actor(null, otherEmail),
                        place == Place.COMMITTER
                                ? new CommitObservation.Actor(user, erasedEmail)
                                : new CommitObservation.Actor(null, otherEmail))
                .storeEmailResolvedCommit(commits);
    }

    private boolean isBlockedBy(int holderPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT count(*) > 0 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                Boolean.class,
                holderPid));
    }

    private void linkContributor(long commit, long user) {
        jdbc.update(
                "UPDATE commit_contributor SET user_id = ? WHERE commit_id = ? AND email = ?",
                user,
                commit,
                erasedEmail);
    }

    private CommitDetailsPersister.Outcome capture(Place place) {
        return capture(place, _ -> null);
    }

    private CommitDetailsPersister.Outcome capture(Place place, Function<String, @Nullable Long> userIdByEmail) {
        var details = new CommitDetails(
                sha,
                "Headline",
                "Body",
                "Name",
                place == Place.AUTHOR ? erasedEmail : otherEmail,
                AT,
                "Name",
                place == Place.COMMITTER ? erasedEmail : otherEmail,
                AT,
                1,
                0,
                1,
                List.of(new CommitDetails.FileChange(
                        "secret-plan.md", CommitFileChange.ChangeType.ADDED, 1, 0, 1, null)),
                List.of(),
                "Headline");
        var origin = new CommitDetailsPersister.Origin(
                Unique.id(),
                DataSource.WEBHOOK,
                IdentityProviderType.GITHUB,
                commitSha -> "https://example.com/" + commitSha,
                userIdByEmail);
        return persister.persist(details, repositories.findById(repository).orElseThrow(), origin, EventAttempt.none());
    }

    private List<@Nullable String> filesOf(long commit) {
        return jdbc.queryForList("SELECT filename FROM commit_file_change WHERE commit_id = ?", String.class, commit);
    }

    private void restrict() {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                provider,
                Long.toString(erasedNativeId));
    }

    /**
     * Erases as a request does: every store selects first, and then each erases in its order. Each receipt counts all
     * that its store selected, also what the mark of a commit removed first.
     */
    private void eraseLinked(long user) {
        var erasure = new Erasure(user);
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
            stores = catalog.contributors().stream()
                    .filter(store -> store.store().startsWith("git_commit")
                            || List.of("commit_contributor", "commit_file_change")
                                    .contains(store.store()))
                    .sorted(Comparator.comparingInt(PersonDataContributor::getOrder))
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
                receipts.put(store.store(), store.erase(selections.get(next), scope));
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
                sha,
                "Headline",
                "Body",
                null,
                AT,
                AT,
                new CommitObservation.Actor(null, place == Place.AUTHOR ? erasedEmail : otherEmail),
                new CommitObservation.Actor(null, place == Place.COMMITTER ? erasedEmail : otherEmail));
        read.storeEmailResolvedCommit(commits);
        read.storeProviderCommit(commits, 1, 1, 1);
        read.storePush(commits, false, 1);
        read.storeGitCapture(commits, 1, 1, 1);
        commits.updateEnrichmentMetadata(
                commit,
                null,
                null,
                null,
                null,
                null,
                "Headline",
                "Body",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        storeContributors(commit, place);
    }

    /** A commit that a sync stored, in which the person takes one place. */
    private long commit(Place place) {
        new CommitObservation(
                        repository,
                        sha,
                        "Headline",
                        "Body",
                        null,
                        AT,
                        AT,
                        new CommitObservation.Actor(null, place == Place.AUTHOR ? erasedEmail : otherEmail),
                        new CommitObservation.Actor(null, place == Place.COMMITTER ? erasedEmail : otherEmail))
                .storeProviderCommit(commits, 1, 1, 1);
        long commit = Objects.requireNonNull(
                commits.findByShaAndRepositoryId(sha, repository).orElseThrow().getId());
        storeContributors(commit, place);
        return commit;
    }

    private void storeContributors(long commit, Place place) {
        for (Place role : Place.values()) {
            if (role == Place.CO_AUTHOR && place != Place.CO_AUTHOR) continue;
            contributors.upsertContributor(
                    commit, null, role.name(), "Name", role == place ? erasedEmail : otherEmail, 0);
        }
    }

    private String textOf(long commit) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT message || ' ' || COALESCE(message_body, 'null') FROM git_commit WHERE id = ?",
                String.class,
                commit));
    }

    /** The message, the author and the committer mark. */
    private String marksOf(long commit) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT concat_ws(' ', authored_text_erased::text, author_erased::text, committer_erased::text)"
                        + " FROM git_commit WHERE id = ?",
                String.class,
                commit));
    }

    /** Every email that the commit and its contributor rows hold. */
    private List<String> emailsOf(long commit) {
        var emails = new ArrayList<String>();
        for (Map<String, @Nullable Object> row : jdbc.queryForList("""
                SELECT author_email AS email FROM git_commit WHERE id = ?
                UNION ALL SELECT committer_email FROM git_commit WHERE id = ?
                UNION ALL SELECT email FROM commit_contributor WHERE commit_id = ?
                """, commit, commit, commit)) {
            if (row.get("email") instanceof String email) emails.add(email);
        }
        return emails;
    }

    /** The signature names the person's login in capitals: GitHub compares logins without regard to case. */
    private String signedBy(long commit, long user) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "UPDATE git_commit SET signature_signer_login = (SELECT upper(login) FROM \"user\" WHERE id = ?)"
                        + " WHERE id = ? RETURNING signature_signer_login",
                String.class,
                user,
                commit));
    }

    private long user(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                Unique.name(login)));
    }
}
