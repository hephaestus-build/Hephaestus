package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.TokenRefresher;
import org.junit.jupiter.api.Test;

interface TokenRefreshContract {
    IntegrationManifest manifest();

    TokenRefresher refresher();

    CredentialBundle unsupportedSource();

    @Test
    default void shouldRejectAnUnsupportedCredentialInsteadOfReturningAStaleToken() {
        var refresh = refresher();
        assertThat(refresh.kind()).isEqualTo(manifest().kind());
        var ref = new IntegrationRef(refresh.kind(), ConnectedManifestContractTest.WORKSPACE, "T1", 11L);
        var source = unsupportedSource();
        assertThatThrownBy(() -> refresh.refresh(ref, source)).isInstanceOf(UnsupportedOperationException.class);
    }
}
