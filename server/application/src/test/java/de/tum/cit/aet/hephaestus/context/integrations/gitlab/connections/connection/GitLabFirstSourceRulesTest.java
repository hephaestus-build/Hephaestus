package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

class GitLabFirstSourceRulesTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.com";

    @Mock
    private GitLabServers instance;

    @Mock
    private AccountIdentityQuery accounts;

    @InjectMocks
    private GitLabFirstSourceRules rules;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRefuseWhenNoAccountIsAuthenticated() {
        when(instance.require(SERVER)).thenReturn(SERVER);
        assertThatThrownBy(() -> rules.requireLinkedPerson(SERVER))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(accounts);
    }

    /** The token goes to the server that the operator configured, however the request writes its address. */
    @Test
    void shouldSendTheTokenOnlyToTheConfiguredServer() {
        var refusal = new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Use the configured server");
        when(instance.require(null)).thenReturn(SERVER);
        when(instance.require("https://GITLAB.example.com/")).thenReturn(SERVER);
        when(instance.require("https://other.example.com")).thenThrow(refusal);

        assertThat(rules.serverUrl(null)).isEqualTo(SERVER);
        assertThat(rules.serverUrl("https://GITLAB.example.com/")).isEqualTo(SERVER);
        assertThatThrownBy(() -> rules.serverUrl("https://other.example.com")).isSameAs(refusal);
    }

    /** Without exactly one link on the server, nobody proved who the owner is. */
    @Test
    void shouldRefuseAnAccountWithoutExactlyOneLinkOnTheServer() {
        when(instance.require(SERVER)).thenReturn(SERVER);
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext("42", new String[0], "token"));
        when(accounts.linkedServers(42L, IdentityProviderType.GITLAB))
                .thenReturn(List.of("https://gitlab.com"))
                .thenReturn(List.of(SERVER, SERVER))
                .thenReturn(List.of("https://gitlab.com", "https://GITLAB.example.com:443/"));

        for (int links = 0; links < 2; links++) {
            assertThatThrownBy(() -> rules.requireLinkedPerson(SERVER))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        }
        assertThatCode(() -> rules.requireLinkedPerson(SERVER)).doesNotThrowAnyException();
    }
}
