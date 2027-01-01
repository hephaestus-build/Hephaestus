package de.tum.cit.aet.hephaestus.accounts.auth.provider;

import static de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType.GITHUB;
import static de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IntegrationAppTest {
    private static final String ADDRESS = "https://git.example.test";

    @Test
    void workspaceAppOnlyWorksInItsWorkspaceEvenOnAnOrganizationServer() {
        var app = IntegrationApp.onServer(1, 21L, 3);
        assertThat(app.permits(1, 21L, 3, null, GITLAB, ADDRESS)).isTrue();
        assertThat(app.permits(1, 21L, 3, 21L, GITLAB, ADDRESS)).isTrue();
        assertThat(app.permits(1, null, 3, null, GITLAB, ADDRESS)).isFalse();
        assertThat(app.permits(1, 22L, 3, null, GITLAB, ADDRESS)).isFalse();
        assertThat(app.permits(1, 21L, 3, 22L, GITLAB, ADDRESS)).isFalse();
        assertThat(app.permits(2, 21L, 3, null, GITLAB, ADDRESS)).isFalse();
        assertThat(app.permits(1, 21L, 4, null, GITLAB, ADDRESS)).isFalse();
    }

    @Test
    void workspaceAppCannotBackASignInMethod() {
        var method = new LoginProvider();
        method.setServerId(3);
        method.setType(GITLAB);
        method.setBaseUrl(ADDRESS);
        method.getApp().assign(1, 21L, 3);
        new OrganizationContext(1, "one.example.test", true)
                .bind()
                .run(() -> assertThatThrownBy(method::registerApp).isInstanceOf(IllegalStateException.class));
    }

    @Test
    void organizationAppUsesItsServerIdAndCannotUseAWorkspaceServer() {
        var app = IntegrationApp.onServer(1, null, 3);
        assertThat(app.permits(1, null, 3, null, GITLAB, ADDRESS)).isTrue();
        assertThat(app.permits(1, 21L, 3, null, GITLAB, ADDRESS)).isTrue();
        assertThat(app.permits(1, 21L, 3, 21L, GITLAB, ADDRESS)).isFalse();
        assertThat(app.permits(1, null, 4, null, GITLAB, ADDRESS)).isFalse();
        assertThat(app.permits(2, null, 3, null, GITLAB, ADDRESS)).isFalse();
    }

    @Test
    void offeredAppNeedsTheSameProviderAndAddressOnEachLocalServer() {
        var app = IntegrationApp.offer(GITLAB, ADDRESS);
        assertThat(app.permits(1, null, 3, null, GITLAB, ADDRESS)).isTrue();
        assertThat(app.permits(2, null, 4, null, GITLAB, ADDRESS)).isTrue();
        assertThat(app.permits(2, null, 4, null, GITHUB, ADDRESS)).isFalse();
        assertThat(app.permits(2, null, 4, null, GITLAB, "https://other.example.test"))
                .isFalse();
        assertThat(app.permits(2, null, 4, 21L, GITLAB, ADDRESS)).isFalse();
        assertThatThrownBy(() -> app.assign(1, null, 3)).isInstanceOf(IllegalStateException.class);
    }
}
