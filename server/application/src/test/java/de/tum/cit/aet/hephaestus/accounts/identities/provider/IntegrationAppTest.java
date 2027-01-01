package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import static de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType.GITHUB;
import static de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.RegisterAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.UpdateAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.WebhookRegistrations;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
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

    @Test
    void shouldNeverLogRegistrationCredentialsOrReturnThemWithSettings() {
        var request = new RegisterAppDTO(
                "SLACK", "https://slack.com", "client", "secret-marker", "A1", "signature-marker", null);
        var update = new UpdateAppDTO(2L, "secret-marker", "signature-marker", null, null);
        assertThat(request.toString() + update).doesNotContain("secret-marker", "signature-marker");
        var app = IntegrationApp.onServer(1, 21L, 3);
        var keys = TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY);
        app.configureSigning("A1", "signature-marker", keys);
        app.replaceClientSecret("secret-marker", keys);
        var clientSet = app.getClientSecretSetAt();
        var signingSet = app.getSigningSecretSetAt();
        assertThat(signingSet).isNotNull();
        app.enable(false, clientSet);
        assertThat(app.getDisabledAt()).isEqualTo(clientSet);
        app.enable(true, clientSet);
        assertThat(app.getDisabledAt()).isNull();
        assertThat(app.getClientSecretSetAt()).isEqualTo(clientSet);
        assertThat(app.getSigningSecretSetAt()).isEqualTo(signingSet);
    }

    @Test
    void shouldBindTheSigningSecretToTheAppAndKeepItOutOfLogs() {
        var secrets = TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY);
        var app = IntegrationApp.onServer(1, 21L, 3);
        app.configureSigning("A123", "signed", secrets);
        assertThat(app.getNativeAppId()).isEqualTo("A123");
        assertThatThrownBy(() -> app.configureSigning("A456", "other", secrets))
                .isInstanceOf(IllegalArgumentException.class);
        app.configureSigning("A123", "replacement", secrets);
        var sealed = secrets.sealText("signed", IntegrationApp.signingBinding(app.getId()));
        assertThatThrownBy(() -> secrets.openText(sealed, IntegrationApp.secretBinding(app.getId())))
                .isInstanceOf(RuntimeException.class);
        var foreign = IntegrationApp.onServer(1, 21L, 3);
        assertThatThrownBy(() -> secrets.openText(sealed, IntegrationApp.signingBinding(foreign.getId())))
                .isInstanceOf(RuntimeException.class);
        assertThat(new WebhookRegistrations.Registration(app.getId(), "A123", "signed").toString())
                .doesNotContain("signed");
    }
}
