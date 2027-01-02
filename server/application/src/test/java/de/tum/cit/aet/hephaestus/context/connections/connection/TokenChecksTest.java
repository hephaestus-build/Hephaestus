package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CheckedConnect.ReconnectSource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation.Disconnected;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.Throttled;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Account;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

class TokenChecksTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.com";

    @Mock
    private TokenCheck check;

    private TokenChecks checks;

    @BeforeEach
    void setUp() {
        when(check.kind()).thenReturn(IntegrationKind.GITLAB);
        checks = new TokenChecks(List.of(check));
    }

    private static Question question(long group) {
        return new Question(SERVER, "glpat-new", Long.toString(group), List.of());
    }

    private static Disconnected disconnected(long id, long group) {
        return new Disconnected(id, question(group));
    }

    private static Answer.Confirmed confirmed(long group) {
        return new Answer.Confirmed(
                new GitLabConfig(SERVER, group, null), new Account("renamed-group", AccountType.ORG), List.of());
    }

    private ReconnectSource reconnect(Disconnected... candidates) {
        return checks.requireConfirmed(IntegrationKind.GITLAB, List.of(candidates), 8L);
    }

    @Test
    void shouldReconnectTheGroupThatTheTokenReachesUnderItsPresentPath() {
        when(check.check(question(43L))).thenReturn(confirmed(43L));

        assertThat(reconnect(disconnected(7L, 42L), disconnected(8L, 43L)))
                .isEqualTo(new ReconnectSource(
                        new BearerToken("glpat-new", null),
                        8L,
                        new TokenCheck.Account("renamed-group", AccountType.ORG),
                        confirmed(43L).config()));
    }

    @Test
    void shouldRefuseAnUnknownConnectionBeforeSendingTheToken() {
        assertThatThrownBy(() -> reconnect(disconnected(7L, 42L))).isInstanceOf(InvalidInputException.class);
        verify(check, never()).check(any());
    }

    @Test
    void shouldNeverTryAnotherGroupWhenTheSelectedOneRefusesTheToken() {
        when(check.check(question(43L))).thenReturn(new Answer.Refused("not 43"));
        assertThatThrownBy(() -> reconnect(disconnected(7L, 42L), disconnected(8L, 43L)))
                .isInstanceOfSatisfying(ErrorResponseException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(refused.getBody().getDetail()).isEqualTo("not 43");
                });
        verify(check, never()).check(question(42L));
    }

    @Test
    void shouldAskForNoOtherGroupWhenGitLabDoesNotAnswer() {
        when(check.check(question(43L))).thenReturn(new Answer.Unanswered("GitLab did not confirm this token"));

        assertThatThrownBy(() -> reconnect(disconnected(7L, 42L), disconnected(8L, 43L)))
                .isInstanceOfSatisfying(ErrorResponseException.class, unanswered -> {
                    assertThat(unanswered.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(unanswered.getBody().getDetail())
                            .isEqualTo("GitLab did not confirm this token, so Hephaestus connected nothing."
                                    + " Try again in a moment.");
                });
        verify(check, never()).check(question(42L));
    }

    @Test
    void shouldPassOnTheWaitWhenTheProviderLimitsRequests() {
        var limit = new Throttled(Instant.now().plus(Duration.ofSeconds(119)));
        when(check.check(any())).thenReturn(new Answer.Unanswered("GitLab limits requests", limit));

        assertThatThrownBy(() -> checks.requireConfirmed(IntegrationKind.GITLAB, question(42L), "kept the stored one"))
                .isInstanceOfSatisfying(ErrorResponseException.class, limited -> {
                    assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(limited.getBody().getDetail())
                            .isEqualTo("GitLab limits requests, so Hephaestus kept the stored one."
                                    + " Try again in 2 minutes.");
                    assertThat(Long.parseLong(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)))
                            .isBetween(60L, 119L);
                });
    }
}
