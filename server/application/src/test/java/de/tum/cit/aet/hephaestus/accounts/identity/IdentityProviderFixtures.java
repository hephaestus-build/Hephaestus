package de.tum.cit.aet.hephaestus.accounts.identity;

import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.util.Objects;
import java.util.Optional;

/** Identity providers that integration tests build on. */
public final class IdentityProviderFixtures {

    private static final String GITHUB_COM = "https://github.com";

    private IdentityProviderFixtures() {}

    /** The github.com provider. Nothing seeds it, so the first test that needs it creates it. */
    public static IdentityProvider gitHub(IdentityProviderRepository providers) {
        return provider(providers, IdentityProviderType.GITHUB, GITHUB_COM);
    }

    /**
     * A GitHub server of the running test alone. {@code lookup} is the {@code @OwnSpy} of the test, and it answers this
     * server for github.com, the only address at which the handlers of GitHub look for theirs.
     */
    public static IdentityProvider ownGitHub(IdentityProviderRepository providers, IdentityProviderLookup lookup) {
        var gitHub =
                provider(providers, IdentityProviderType.GITHUB, "https://" + Unique.name("github") + ".example.test");
        doReturn(Optional.of(Objects.requireNonNull(gitHub.getId())))
                .when(lookup)
                .findId(IdentityProviderType.GITHUB, GITHUB_COM);
        return gitHub;
    }

    /**
     * The provider at this address, which other tests may use too. It is stored on a connection of its own, so that
     * another test finds it before the transaction of this one ends.
     */
    public static IdentityProvider provider(
            IdentityProviderRepository providers, IdentityProviderType type, String serverUrl) {
        return providers.findByTypeAndServerUrl(type, serverUrl).orElseGet(() -> {
            PostgreSQLTestContainer.ownerJdbc()
                    .update("""
                            INSERT INTO identity_provider(type, server_url, outline_origin, created_at)
                            VALUES (?, ?, ?, now()) ON CONFLICT (type, server_url) DO NOTHING
                            """, type.name(), serverUrl, IdentityProvider.outlineOrigin(type.name(), serverUrl));
            return providers.findByTypeAndServerUrl(type, serverUrl).orElseThrow();
        });
    }
}
