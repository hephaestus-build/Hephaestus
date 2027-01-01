package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class IntegrationTextIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private IntegrationText text;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private record People(IdentityProvider provider, ProviderUser person, ProviderUser other) {}

    @Test
    void shouldFindTheCommentsOfThePersonOnGitHubOnlyInTheWorkspaceThatHasThem() {
        var people = people(ensureGitHubProvider());

        assertOnlyTheWordsOfEachWorkspace(people, "comment", (place, author, words) -> {
            var change = StoredWorkFixtures.work(jdbc, place, true, 1, "A change", null);
            StoredWorkFixtures.message(jdbc, change, author.getId(), words, Instant.now());
        });
    }

    @Test
    void shouldFindTheNotesOfThePersonOnGitLabOnlyInTheWorkspaceThatHasThem() {
        var people = people(ensureGitLabProvider());

        assertOnlyTheWordsOfEachWorkspace(people, "note", (place, author, words) -> {
            var issue = StoredWorkFixtures.work(jdbc, place, false, 1, "An issue", null);
            StoredWorkFixtures.message(jdbc, issue, author.getId(), words, Instant.now());
        });
    }

    @Test
    void shouldFindTheMilestonesOfThePersonOnlyInTheWorkspaceThatHasThem() {
        var people = people(ensureGitHubProvider());

        assertOnlyTheWordsOfEachWorkspace(
                people,
                "milestone",
                (place, author, words) -> jdbc.update("""
                        INSERT INTO github.milestone (server_id, repository_id, number, title, state, description, creator_id)
                        VALUES (?, ?, 1, 'Launch', 'OPEN', ?, ?)
                        """, place.serverId(), place.id(), words, author.getId()));
    }

    /** A link to the work is no quotation of it, but the person took part, so copies can name them. */
    @Test
    void shouldTakeNoAddressAndNoNameOfABranchAsWords() {
        var people = people(ensureGitHubProvider());
        long workspace = workspace(people, "addresses");
        StoredWorkFixtures.work(
                jdbc,
                place(people, workspace, "addresses"),
                true,
                1,
                "Rename",
                null,
                people.person().getId(),
                Instant.now());

        assertThat(words(people, workspace)).containsExactly("");
    }

    private interface Writes {
        void store(Place place, ProviderUser author, String words);
    }

    private void assertOnlyTheWordsOfEachWorkspace(People people, String name, Writes writes) {
        long first = workspace(people, name + "-first");
        long second = workspace(people, name + "-second");
        long without = workspace(people, name + "-without");
        writes.store(place(people, first, name + "-first"), people.person(), "The first retry hides the real failure.");
        writes.store(place(people, second, name + "-second"), people.person(), "The second cache never expires here.");
        writes.store(place(people, without, name + "-without"), people.other(), "The words of a person who stays.");

        assertThat(words(people, first))
                .contains("The first retry hides the real failure.")
                .doesNotContain("The second cache never expires here.");
        assertThat(words(people, second))
                .contains("The second cache never expires here.")
                .doesNotContain("The first retry hides the real failure.");
        assertThat(words(people, without)).isEmpty();
    }

    private List<String> words(People people, long workspace) {
        var person = people.person();
        var identity = new PersonIdentity(
                Objects.requireNonNull(people.provider().getId()), Long.toString(person.getNativeId()), null);
        var scope = new PersonScope(null, List.of(identity), List.of(Objects.requireNonNull(person.getId())));
        var words = new ArrayList<String>();
        text.collect(new TextErasure.Request(UUID.randomUUID(), workspace, scope), words::add);
        return words;
    }

    private People people(IdentityProvider provider) {
        return new People(
                provider,
                userRepository.save(TestUserFactory.createUser(430_001L, "leaving", provider)),
                userRepository.save(TestUserFactory.createUser(430_002L, "staying", provider)));
    }

    private long workspace(People people, String slug) {
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, people.other());
        connectActivitySource(workspace, people.provider());
        return Objects.requireNonNull(workspace.getId());
    }

    private Place place(People people, long workspace, String name) {
        var place = StoredWorkFixtures.place(jdbc, people.provider(), "acme/" + name, 430_100L + workspace, "PRIVATE");
        StoredWorkFixtures.connect(jdbc, workspace, WorkspaceTestFixtures.sourceId(workspace), place);
        return place;
    }
}
