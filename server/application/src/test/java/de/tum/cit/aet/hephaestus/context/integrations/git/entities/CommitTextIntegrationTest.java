package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class CommitTextIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private CommitText text;

    @Autowired
    private CommitRepository commits;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private IdentityProvider provider;
    private ProviderUser person;
    private ProviderUser other;

    @BeforeEach
    void people() {
        provider = ensureGitHubProvider();
        person = userRepository.save(TestUserFactory.createUser(430_001L, "leaving", provider));
        other = userRepository.save(TestUserFactory.createUser(430_002L, "staying", provider));
    }

    @Test
    void shouldFindTheMessagesOfThePersonOnlyInTheWorkspaceThatHasThem() {
        long first = workspaceWithCommit("commit-first", person, person, "The first retry hides the real failure.");
        long second = workspaceWithCommit("commit-second", person, person, "The second cache never expires here.");
        long without = workspaceWithCommit("commit-without", other, other, "The words of a person who stays.");

        assertThat(words(first)).containsExactly("", "The first retry hides the real failure.");
        assertThat(words(second)).containsExactly("", "The second cache never expires here.");
        assertThat(words(without)).isEmpty();
    }

    /** Who only applied a change did not write its message. They took part, so copies can name them. */
    @Test
    void shouldTakeNoMessageFromThePersonWhoOnlyCommittedIt() {
        long workspace = workspaceWithCommit("committed", other, person, "The words of a person who stays.");

        assertThat(words(workspace)).containsExactly("");
    }

    private long workspaceWithCommit(String slug, ProviderUser author, ProviderUser committer, String message) {
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, other);
        long id = Objects.requireNonNull(workspace.getId());
        OrganizationJobs.workspace(id).run(() -> {
            connectActivitySource(workspace, provider);
            long connection = WorkspaceTestFixtures.sourceId(id);
            var place = StoredWorkFixtures.place(jdbc, provider, "acme/" + slug, 430_100L + id, "PRIVATE");
            StoredWorkFixtures.connect(jdbc, id, connection, place);
            place.select(id, connection);
            new CommitObservation(
                            place.id(),
                            "c".repeat(40),
                            message,
                            null,
                            Instant.now(),
                            Instant.now(),
                            new CommitObservation.Actor(author.getId(), author.getNativeId() + "@example.org"),
                            new CommitObservation.Actor(committer.getId(), committer.getNativeId() + "@example.org"))
                    .storeProviderCommit(commits, 1, 1, 1);
        });
        return id;
    }

    private List<String> words(long workspace) {
        var identity =
                new PersonIdentity(Objects.requireNonNull(provider.getId()), Long.toString(person.getNativeId()), null);
        var scope = new PersonScope(null, List.of(identity), List.of(Objects.requireNonNull(person.getId())));
        var words = new ArrayList<String>();
        text.collect(new TextErasure.Request(UUID.randomUUID(), workspace, scope), words::add);
        return words;
    }
}
