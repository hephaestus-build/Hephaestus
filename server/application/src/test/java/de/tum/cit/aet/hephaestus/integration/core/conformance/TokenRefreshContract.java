package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.TokenRefresher;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import org.junit.jupiter.api.Test;

interface TokenRefreshContract {
    IntegrationManifest manifest();

    TokenRefresher refresher();

    CredentialBundle unsupportedSource();

    record Mint(TokenRefresher service, CredentialBundle source, BearerToken expected) {}

    Mint supportedCredential();

    @Test
    default void shouldReturnTheTokenAndExpiryForTheRequestedCredential() {
        var mint = supportedCredential();
        assertThat(mint.service().kind()).isEqualTo(manifest().kind());
        var ref = new IntegrationRef(manifest().kind(), ConnectedManifestContractTest.WORKSPACE, "T1", 11L);
        var issued = mint.service().refresh(ref, mint.source());
        assertThat(issued.token()).isEqualTo(mint.expected().token());
        assertThat(issued.expiresAt()).isEqualTo(mint.expected().expiresAt());
    }

    @Test
    default void shouldRejectAnUnsupportedCredentialInsteadOfReturningAStaleToken() {
        var refresh = refresher();
        assertThat(refresh.kind()).isEqualTo(manifest().kind());
        var ref = new IntegrationRef(refresh.kind(), ConnectedManifestContractTest.WORKSPACE, "T1", 11L);
        var source = unsupportedSource();
        assertThatThrownBy(() -> refresh.refresh(ref, source)).isInstanceOf(UnsupportedOperationException.class);
    }
}
