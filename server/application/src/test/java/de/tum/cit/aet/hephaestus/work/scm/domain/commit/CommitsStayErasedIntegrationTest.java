package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.privacy.ScmPersonDataCatalog;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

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
    private CommitContributorRepository contributors;

    @Autowired
    private CommitDetailsPersister persister;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ScmPersonDataCatalog catalog;

    @Autowired
    private JdbcTemplate jdbc;

    private long provider;
    private long repository;

    @BeforeEach
    void aRepository() {
        databaseTestUtils.cleanDatabase();
        provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        repository = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                  html_url,pushed_at,visibility)
                VALUES (961930101,?,'repo','commits-stay/erased',false,false,false,'https://example.com/repo',now(),
                  'PUBLIC')
                RETURNING id
                """, Long.class, provider));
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

        commits.markErased(commit, place == Place.AUTHOR, place == Place.CO_AUTHOR, place == Place.COMMITTER);

        assertThat(textOf(commit)).isEqualTo(place.wrote() ? " null" : "Headline Body");
        assertThat(filesOf(commit)).isEqualTo(place.wrote() ? List.of() : List.of("secret-plan.md"));
        // An unlinked co-author who is already stored stays: nothing says which co-author the provider named.
        if (place != Place.CO_AUTHOR) assertThat(emailsOf(commit)).containsOnly(OTHER);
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
        long erased = user(ERASED_NATIVE_ID, "erased");
        linkContributor(commit, erased);
        restrict();
        eraseLinked(erased);

        readAgain(commit, place);

        assertThat(emailsOf(commit)).containsOnly(OTHER);
        assertThat(marksOf(commit))
                .isEqualTo(place.wrote() + " " + (place == Place.AUTHOR) + " " + (place == Place.COMMITTER));
    }

    /** The contributor row can name another person than the commit, whose own link and email then stay. */
    @Test
    void shouldKeepTheLiveAuthorOfACommitWhoseContributorRowNamesTheErasedPerson() {
        long commit = commit(Place.AUTHOR);
        long live = user(961_930_005L, "live");
        jdbc.update("UPDATE git_commit SET author_id = ?, author_email = ? WHERE id = ?", live, OTHER, commit);
        long erased = user(ERASED_NATIVE_ID, "erased");
        linkContributor(commit, erased);
        restrict();

        eraseLinked(erased);

        assertThat(jdbc.queryForObject("SELECT author_id FROM git_commit WHERE id = ?", Long.class, commit))
                .isEqualTo(live);
        assertThat(marksOf(commit)).isEqualTo("true false false");
        assertThat(emailsOf(commit)).containsOnly(OTHER);
    }

    /** The contributor row and the commit can hold different emails. The other one belongs to somebody else. */
    @Test
    void shouldKeepAnotherPersonsEmailOnACommitWhoseContributorRowNamesTheErasedPerson() {
        long commit = commit(Place.COMMITTER);
        jdbc.update("UPDATE git_commit SET committer_email = ? WHERE id = ?", OTHER, commit);
        long erased = user(ERASED_NATIVE_ID, "erased");
        linkContributor(commit, erased);
        restrict();

        eraseLinked(erased);

        assertThat(jdbc.queryForObject("SELECT committer_email FROM git_commit WHERE id = ?", String.class, commit))
                .isEqualTo(OTHER);
        assertThat(marksOf(commit)).isEqualTo("false false false");
    }

    /**
     * A link that a race or an earlier release left: the next write to the commit also removes the stored file list.
     */
    @Test
    void shouldRemoveTheFileListWhenACommitThatStillNamesAnErasedAuthorIsWrittenAgain() {
        long commit = commit(Place.AUTHOR);
        assertThat(capture(Place.AUTHOR)).isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);
        long erased = user(ERASED_NATIVE_ID, "erased");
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
        long erased = user(ERASED_NATIVE_ID, "erased");
        restrict();

        assertThat(capture(Place.AUTHOR, email -> ERASED.equals(email) ? erased : null))
                .isEqualTo(CommitDetailsPersister.Outcome.CAPTURED);

        assertThat(filesOf(commit)).isEmpty();
        assertThat(marksOf(commit)).isEqualTo("true true false");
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

    /** Links the person to their place on the commit, and erases them as a request does. */
    private void erase(long commit, Place place) {
        long erased = user(ERASED_NATIVE_ID, "erased");
        switch (place) {
            case AUTHOR -> jdbc.update("UPDATE git_commit SET author_id = ? WHERE id = ?", erased, commit);
            case COMMITTER -> jdbc.update("UPDATE git_commit SET committer_id = ? WHERE id = ?", erased, commit);
            case CO_AUTHOR -> {}
        }
        linkContributor(commit, erased);
        restrict();
        eraseLinked(erased);
    }

    private void linkContributor(long commit, long user) {
        jdbc.update(
                "UPDATE commit_contributor SET user_id = ? WHERE commit_id = ? AND email = ?", user, commit, ERASED);
    }

    private CommitDetailsPersister.Outcome capture(Place place) {
        return capture(place, _ -> null);
    }

    private CommitDetailsPersister.Outcome capture(Place place, Function<String, @Nullable Long> userIdByEmail) {
        var details = new CommitDetails(
                SHA,
                "Headline",
                "Body",
                "Name",
                place == Place.AUTHOR ? ERASED : OTHER,
                AT,
                "Name",
                place == Place.COMMITTER ? ERASED : OTHER,
                AT,
                1,
                0,
                1,
                List.of(new CommitDetails.FileChange(
                        "secret-plan.md", CommitFileChange.ChangeType.ADDED, 1, 0, 1, null)),
                List.of(),
                "Headline");
        var origin = new CommitDetailsPersister.Origin(
                1L,
                DataSource.WEBHOOK,
                IdentityProviderType.GITHUB,
                sha -> "https://example.com/" + sha,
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
                Long.toString(ERASED_NATIVE_ID));
    }

    /**
     * Erases as a request does: every store selects first, and then each erases in its order. Each receipt counts all
     * that its store selected, also what the mark of a commit removed first.
     */
    private void eraseLinked(long user) {
        var scope = new PersonScope(null, List.of(), List.of(user));
        var stores = catalog.contributors().stream()
                .filter(store -> store.store().startsWith("git_commit")
                        || List.of("commit_contributor", "commit_file_change").contains(store.store()))
                .sorted(Comparator.comparingInt(PersonDataContributor::getOrder))
                .toList();
        var selections = stores.stream().map(store -> store.select(scope)).toList();
        for (int i = 0; i < stores.size(); i++) {
            assertThat(stores.get(i).erase(selections.get(i), scope))
                    .as(stores.get(i).store())
                    .isEqualTo(selections.get(i).rows().size());
        }
    }

    private void readAgain(long commit, Place place) {
        var read = new CommitObservation(
                repository,
                SHA,
                "Headline",
                "Body",
                null,
                AT,
                AT,
                new CommitObservation.Actor(null, place == Place.AUTHOR ? ERASED : OTHER),
                new CommitObservation.Actor(null, place == Place.COMMITTER ? ERASED : OTHER));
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
                null,
                null);
        storeContributors(commit, place);
    }

    /** A commit that a sync stored, in which the person takes one place. */
    private long commit(Place place) {
        new CommitObservation(
                        repository,
                        SHA,
                        "Headline",
                        "Body",
                        null,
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

    private long user(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                login));
    }
}
