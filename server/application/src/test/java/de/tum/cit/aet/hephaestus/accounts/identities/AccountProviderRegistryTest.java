package de.tum.cit.aet.hephaestus.accounts.identities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.IdentityKey;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ScmIdentityLookup;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class AccountProviderRegistryTest {

    private IdentityProviderLookup providers;
    private ScmIdentityLookup users;
    private AccountProviderRegistry resolver;
    private IdentityProviderLookup.Registration namespaces;
    private IdentityProviderLookup.WorkspaceSources connections;

    @BeforeEach
    void setup() {
        providers = mock(IdentityProviderLookup.class);
        users = mock(ScmIdentityLookup.class);
        namespaces = mock(IdentityProviderLookup.Registration.class);
        connections = mock(IdentityProviderLookup.WorkspaceSources.class);
        resolver = new AccountProviderRegistry(providers, users, connections, namespaces);
    }

    @Test
    void shouldReadOnlyExistingEquivalentProviderOriginsWithoutRegisteringOne() {
        when(providers.findByOrigin(IdentityProviderType.OUTLINE, "https://outline.example.test"))
                .thenReturn(Optional.of(stamped(IdentityProviderType.OUTLINE, "HTTPS://Outline.Example.test:443/", 4)));
        assertThat(resolver.findServerId("OUTLINE", "HTTPS://Outline.example.test:443/"))
                .contains(4L);
        assertThat(resolver.findServerId("OUTLINE", "https://outline.example.test/path"))
                .isEmpty();
        assertThat(resolver.findServerId("OUTLINE", "https://another.example.test"))
                .isEmpty();
        assertThat(resolver.findServerId("OUTLINE", "not a URL")).isEmpty();
        assertThat(resolver.findServerId("GITLAB", "https://outline.example.test"))
                .isEmpty();
        verify(namespaces, never()).registerIdentityProvider(any(), any());
    }

    @Test
    void shouldKeepIssuerPathsDistinctWhenRegisteringAnOidcProvider() {
        String issuer = "https://id.example.test/realms/course";
        stubRegistration(IdentityProviderType.OIDC, issuer, 9L);

        assertThat(resolver.resolveServerId("OIDC", issuer)).isEqualTo(9L);
        verify(providers).findId(IdentityProviderType.OIDC, issuer);
    }

    @Test
    void shouldCheckTheActiveSourceInTheRequestedWorkspaceAtTheCanonicalOrigin() {
        var key = new IdentityKey(4L, "42", "");
        when(providers.requireByIds(Set.of(4L)))
                .thenReturn(Map.of(4L, stamped(IdentityProviderType.GITLAB, "HTTPS://GitLab.Example.test:443/", 4L)));
        var source = new IdentityProviderLookup.WorkspaceSources.Source(
                3L, IdentityProviderType.GITLAB, "https://gitlab.example.test", "");
        when(connections.activeSources(7L)).thenReturn(List.of(source));
        assertThat(resolver.visibleOrigins(7L, List.of(key))).containsOnlyKeys(key);
        assertThat(resolver.visibleOrigins(8L, List.of(key))).isEmpty();
        when(connections.activeSources(7L))
                .thenReturn(List.of(
                        new IdentityProviderLookup.WorkspaceSources.Source(4L, source.type(), source.origin(), ""),
                        source));
        assertThat(resolver.visibleOrigins(7L, List.of(key)).values())
                .extracting(ProviderReference.Origin::sourceKey)
                .containsExactly("3");
    }

    private void stubRegistration(IdentityProviderType type, String origin, long id) {
        when(namespaces.registerIdentityProvider(type, origin)).thenReturn(id);
    }

    @Test
    void upsertsGithubComOrigin() {
        stubRegistration(IdentityProviderType.GITHUB, "https://github.com", 7L);

        assertThat(resolver.resolveServerId("GITHUB", "https://github.com")).isEqualTo(7L);
    }

    @Test
    void shouldRefuseAGitLabPathBeforeLookingUpOrRegisteringItsOrigin() {
        String url = "https://gitlab.example.test/sub/path";
        assertThatThrownBy(() -> resolver.resolveServerId("GITLAB", url)).isInstanceOf(IllegalStateException.class);
        assertThat(resolver.findServerId("GITLAB", url)).isEmpty();
        verify(providers, never()).findByOrigin(any(), any());
        verify(namespaces, never()).registerIdentityProvider(any(), any());
    }

    @Test
    void preservesExplicitPort() {
        stubRegistration(IdentityProviderType.GITLAB, "https://gitlab.example.test:8443", 9L);

        assertThat(resolver.resolveServerId("GITLAB", "https://gitlab.example.test:8443"))
                .isEqualTo(9L);
    }

    @Test
    void reusesExistingProviderRow() {
        when(providers.findByOrigin(IdentityProviderType.GITLAB, "https://gitlab.lrz.de"))
                .thenReturn(Optional.of(stamped(IdentityProviderType.GITLAB, "https://gitlab.lrz.de", 3L)));

        assertThat(resolver.resolveServerId("GITLAB", "https://gitlab.lrz.de")).isEqualTo(3L);
    }

    @Test
    void shouldFindTheRowByTheCanonicalOrigin() {
        when(providers.findByOrigin(IdentityProviderType.GITLAB, "https://gitlab.example.test"))
                .thenReturn(Optional.of(stamped(IdentityProviderType.GITLAB, "https://gitlab.example.test", 10L)));

        assertThat(resolver.resolveServerId("GITLAB", "HTTPS://GitLab.Example.test:443"))
                .isEqualTo(10L);
    }

    @Test
    void shouldReuseARowThatSpellsTheSameOriginDifferently() {
        when(providers.findByOrigin(IdentityProviderType.GITLAB, "https://gitlab.lrz.de"))
                .thenReturn(Optional.of(stamped(IdentityProviderType.GITLAB, "HTTPS://GitLab.lrz.de:443", 4L)));

        assertThat(resolver.resolveServerId("GITLAB", "https://gitlab.lrz.de")).isEqualTo(4L);
    }

    @Test
    void shouldReportTheServerUrlAsItsCanonicalOrigin() {
        when(providers.findById(4L))
                .thenReturn(Optional.of(stamped(IdentityProviderType.GITLAB, "HTTPS://GitLab.lrz.de:443", 4L)));

        assertThat(resolver.providerServerUrl(4L)).isEqualTo("https://gitlab.lrz.de");
    }

    @Test
    void providerTypeNameIsUnknownForNull() {
        assertThat(resolver.providerTypeName(null)).isEqualTo("UNKNOWN");
    }

    private static IdentityProviderLookup.Provider stamped(IdentityProviderType type, String serverUrl, long id) {
        return new IdentityProviderLookup.Provider(id, type, serverUrl);
    }
}
