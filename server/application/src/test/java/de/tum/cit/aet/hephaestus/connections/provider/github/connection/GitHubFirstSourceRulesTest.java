package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class GitHubFirstSourceRulesTest extends BaseUnitTest {
    @Mock
    private CurrentAccountUsers accounts;

    @InjectMocks
    private GitHubFirstSourceRules rules;

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {" ", "https://github.com", "https://GitHub.com/"})
    void shouldReadGitHubWhenTheRequestNamesItOrNoServer(@Nullable String serverUrl) {
        assertThat(rules.serverUrl(serverUrl)).isEqualTo("https://github.com");
    }

    /** Sync reads github.com only, so a token for another server must not go there. */
    @Test
    void shouldRefuseAnotherServer() {
        assertThatThrownBy(() -> rules.serverUrl("https://github.example.com"))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(refused.getReason()).startsWith("Hephaestus reads GitHub only from https://github.com");
                });
    }

    @Test
    void shouldRefuseAPersonWithoutAGitHubLink() {
        when(accounts.providerLinks("GITHUB")).thenReturn(List.of()).thenReturn(List.of("https://github.com"));

        assertThatThrownBy(() -> rules.requireLinkedPerson(null)).isInstanceOf(AccessForbiddenException.class);
        assertThatCode(() -> rules.requireLinkedPerson(null)).doesNotThrowAnyException();
    }

    /** The check reads the login only, so an ID that a person sends must be refused before it. */
    @Test
    void shouldNotFindAnAccountByItsId() {
        assertThat(rules.findsAccountById()).isFalse();
    }
}
