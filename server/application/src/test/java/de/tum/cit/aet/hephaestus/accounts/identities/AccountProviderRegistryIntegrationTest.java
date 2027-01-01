package de.tum.cit.aet.hephaestus.accounts.identities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.IdentityKey;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

class AccountProviderRegistryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AccountProviderRegistry resolver;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void shouldNeverUseAnOldGitLabPathAsTheLoginProviderAtTheRoot() {
        String origin = "https://legacy-" + UUID.randomUUID() + ".example.test";
        var old = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin + "/other"));

        assertThat(resolver.providerServerUrl(old.getId())).isNull();
        assertThatThrownBy(() -> resolver.resolveServerId("GITLAB", origin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stored provider address");
        assertThat(resolver.findServerId("GITLAB", origin)).isEmpty();
        assertThat(resolver.visibleOrigins(
                        7L, List.of(new IdentityKey(Objects.requireNonNull(old.getId()), "user", ""))))
                .isEmpty();
    }

    @Test
    void shouldCommitTheNewProviderBeforeAnotherProvisioningTransactionReadsIt() {
        String origin = "https://committed-" + UUID.randomUUID() + ".example.test";
        var outer = new TransactionTemplate(transactionManager);
        var reader = new TransactionTemplate(transactionManager);
        reader.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Long id = outer.execute(status -> {
            long created = resolver.resolveServerId("GITLAB", origin + "/");
            var visible = reader.execute(read -> providers.existsById(created));
            assertThat(visible).isTrue();
            status.setRollbackOnly();
            return created;
        });
        assertThat(providers.findById(Objects.requireNonNull(id)))
                .hasValueSatisfying(
                        provider -> assertThat(provider.getServerUrl()).isEqualTo(origin));
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void shouldBindSourceVisibilityToTheWorkspaceAndActiveConnection() {
        String suffix = UUID.randomUUID().toString();
        String origin = "https://visible-" + suffix + ".example.test";
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, origin));
        var wrongKind = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        var mine = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("visible-" + suffix));
        var other = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("hidden-" + suffix));
        var connection = new Connection(
                mine.getId(), IntegrationKind.OUTLINE, new OutlineConfig(origin + "/", "team-" + suffix));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        long id = Objects.requireNonNull(provider.getId());
        assertThat(resolver.visibleOrigins(mine.getId(), List.of(new IdentityKey(id, "user", "team-" + suffix))))
                .hasSize(1);
        assertThat(resolver.visibleOrigins(other.getId(), List.of(new IdentityKey(id, "user", "team-" + suffix))))
                .isEmpty();
        assertThat(resolver.visibleOrigins(
                        mine.getId(),
                        List.of(new IdentityKey(Objects.requireNonNull(wrongKind.getId()), "user", "team-" + suffix))))
                .isEmpty();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);
        assertThat(resolver.visibleOrigins(mine.getId(), List.of(new IdentityKey(id, "user", "team-" + suffix))))
                .isEmpty();
    }

    @Test
    void shouldReuseEquivalentProviderOriginsDuringIndependentRegistration() {
        String host = "origin-" + UUID.randomUUID() + ".example.test";
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "HTTPS://" + host + ":443/"));
        long id = Objects.requireNonNull(provider.getId());
        assertThat(resolver.findServerId("GITLAB", "https://" + host + "/")).contains(id);
        assertThat(resolver.findServerId("GITHUB", "https://" + host)).isEmpty();
        assertThat(resolver.resolveServerId("GITLAB", "https://" + host)).isEqualTo(id);
        assertThat(resolver.providerServerUrl(id)).isEqualTo("https://" + host);
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void shouldBatchOnlyExactProviderSubjectAndUnscopedTeamMatches() {
        String suffix = UUID.randomUUID().toString();
        var first = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://first-" + suffix + ".example.test"));
        var second = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://second-" + suffix + ".example.test"));
        var firstUser = users.saveAndFlush(TestUserFactory.createUser(7, "batch-first-" + suffix, first));
        var secondUser = users.saveAndFlush(TestUserFactory.createUser(8, "batch-second-" + suffix, second));
        users.saveAndFlush(TestUserFactory.createUser(8, "batch-unrequested-" + suffix, first));
        for (int number : List.of(7, 99)) {
            var ofTeam = TestUserFactory.createUser(number, "batch-team-" + number + suffix, first);
            ofTeam.setProviderTeamId("team");
            users.saveAndFlush(ofTeam);
        }
        var firstKey = new GitProviderRegistry.IdentityKey(Objects.requireNonNull(first.getId()), "7", "");
        var secondKey = new GitProviderRegistry.IdentityKey(Objects.requireNonNull(second.getId()), "8", "");
        var profiles = resolver.profiles(List.of(
                firstKey,
                secondKey,
                new GitProviderRegistry.IdentityKey(firstKey.serverId(), "7", "team"),
                new GitProviderRegistry.IdentityKey(firstKey.serverId(), "U7", ""),
                new GitProviderRegistry.IdentityKey(firstKey.serverId(), "99", "")));
        assertThat(profiles).containsOnlyKeys(firstKey, secondKey);
        assertThat(profiles.get(firstKey))
                .isEqualTo(new GitProviderRegistry.IdentityProfile(
                        firstUser.getId(),
                        firstUser.getLogin(),
                        firstUser.getName(),
                        firstUser.getAvatarUrl(),
                        firstUser.getHtmlUrl()));
        assertThat(profiles.get(secondKey))
                .isEqualTo(new GitProviderRegistry.IdentityProfile(
                        secondUser.getId(),
                        secondUser.getLogin(),
                        secondUser.getName(),
                        secondUser.getAvatarUrl(),
                        secondUser.getHtmlUrl()));
        assertThat(resolver.profiles(List.of())).isEmpty();
    }
}
