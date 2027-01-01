package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.LoginProviderQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider.LinkableConnection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;

class WorkspaceOnboardingLinksTest extends BaseUnitTest {
    @Mock
    private ConnectedProvider connected;

    @Mock
    private LoginProviderQuery providers;

    @Mock
    private AccountIdentityQuery identities;

    @Mock
    private IdentityProviderLookup registry;

    private WorkspaceOnboardingLinks links;

    @BeforeEach
    void setUp() {
        links = new WorkspaceOnboardingLinks(connected, providers, identities, registry);
    }

    private LinkableConnection slack() {
        return new LinkableConnection(
                9L, IntegrationKind.SLACK, true, "https://slack.com", "T123", "Engineering", null);
    }

    private void identity(String type, String server, String team) {
        when(identities.activeLinksForAccount(10L))
                .thenReturn(List.of(new AccountIdentityQuery.IdentityView(1L, 2L, "U123", team == null ? "" : team)));
        when(registry.requireByIds(Set.of(2L)))
                .thenReturn(Map.of(
                        2L, new IdentityProviderLookup.Provider(2L, IdentityProviderType.valueOf(type), server)));
    }

    @Test
    void shouldRequireTheWorkspaceSlackTeamNotAnySlackLink() {
        when(connected.findLinkable(1L)).thenReturn(List.of(slack()));
        when(providers.enabledProviders())
                .thenReturn(List.of(new LoginProviderQuery.Provider("slack", "Slack", "SLACK", "https://slack.com")));
        identity("SLACK", "https://slack.com", "OTHER");
        var result = links.options(1L, 10L, List.of(9L));
        assertThat(result).singleElement().satisfies(link -> {
            assertThat(link.required()).isTrue();
            assertThat(link.available()).isTrue();
            assertThat(link.linked()).isFalse();
        });
    }

    @Test
    void shouldRecognizeVerifiedSlackLinkWhenItsLoginProviderIsDisabled() {
        when(connected.findLinkable(1L)).thenReturn(List.of(slack()));
        identity("SLACK", "https://slack.com", "T123");
        assertThat(links.options(1L, 10L, List.of(9L))).singleElement().satisfies(link -> {
            assertThat(link.available()).isFalse();
            assertThat(link.linked()).isTrue();
        });
    }

    @Test
    void shouldNotAcceptAnOutlineLinkFromAnotherServerWithTheSameTeamId() {
        var connection = new LinkableConnection(
                9L, IntegrationKind.OUTLINE, true, "https://docs.example.org", "team", null, null);
        when(connected.findLinkable(1L)).thenReturn(List.of(connection));
        when(providers.enabledProviders())
                .thenReturn(List.of(
                        new LoginProviderQuery.Provider("outline", "Outline", "OUTLINE", "https://docs.example.org")));
        identity("OUTLINE", "https://other.example.org", "team");
        assertThat(links.options(1L, 10L, List.of(9L))).singleElement().satisfies(link -> {
            assertThat(link.available()).isTrue();
            assertThat(link.linked()).isFalse();
        });
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldNameALinkWithoutANameAfterItsTool(IntegrationKind kind) {
        when(connected.findLinkable(1L))
                .thenReturn(List.of(new LinkableConnection(9L, kind, true, "https://example.org", "team", null, " ")));

        assertThat(links.options(1L, 10L, List.of()))
                .singleElement()
                .satisfies(link -> assertThat(link.displayName()).isEqualTo(kind.displayName()));
    }

    @Test
    void shouldKeepRemovedRequiredConnectionsVisibleInsteadOfWaivingThem() {
        assertThat(links.options(1L, 10L, List.of(9L))).singleElement().satisfies(link -> {
            assertThat(link.connectionId()).isEqualTo(9L);
            assertThat(link.required()).isTrue();
            assertThat(link.available()).isFalse();
            assertThat(link.linked()).isFalse();
        });
    }

    @Test
    void shouldOfferNoLinkToAnEndedConnection() {
        when(connected.findLinkable(1L))
                .thenReturn(List.of(new LinkableConnection(
                        9L, IntegrationKind.SLACK, false, "https://slack.com", "T123", "Engineering", null)));
        when(providers.enabledProviders())
                .thenReturn(List.of(new LoginProviderQuery.Provider("slack", "Slack", "SLACK", "https://slack.com")));

        assertThat(links.options(1L, 10L, List.of(9L))).singleElement().satisfies(link -> {
            assertThat(link.required()).isTrue();
            assertThat(link.available()).isFalse();
        });
    }

    @Test
    void shouldRejectMalformedOriginsEvenWhenBothAreMalformed() {
        var connection = new LinkableConnection(9L, IntegrationKind.OUTLINE, true, "not-a-url", "team", null, null);
        when(connected.findLinkable(1L)).thenReturn(List.of(connection));
        when(providers.enabledProviders())
                .thenReturn(List.of(new LoginProviderQuery.Provider("outline", "Outline", "OUTLINE", "not-a-url")));
        assertThat(links.options(1L, 10L, List.of(9L))).singleElement().satisfies(link -> {
            assertThat(link.available()).isFalse();
            assertThat(link.linked()).isFalse();
        });
    }
}
