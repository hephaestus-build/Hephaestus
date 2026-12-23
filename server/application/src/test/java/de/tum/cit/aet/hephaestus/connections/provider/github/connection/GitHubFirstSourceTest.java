package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Confirmed;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Request;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitHubFirstSourceTest extends BaseUnitTest {

    private final CurrentAccountUsers accounts = mock(CurrentAccountUsers.class);
    private final ConnectionProvisioning connect = mock(ConnectionProvisioning.class);
    private final List<ClientRequest> asked = new ArrayList<>();

    /** A person stored as an organization would keep their name after their erasure, so GitHub decides the type. */
    @ParameterizedTest
    @CsvSource({"Organization, ORG", "User, USER"})
    void shouldTakeTheAccountTypeFromGitHub(String type, AccountType expected) {
        var source = source(HttpStatus.OK, "{\"id\":42,\"type\":\"" + type + "\",\"login\":\"octo\"}");

        assertThat(source.confirm(request(null)))
                .isEqualTo(new Confirmed("https://github.com", "octo", 42L, expected, null, List.of()));

        assertThat(asked).singleElement().satisfies(request -> {
            assertThat(request.url()).hasToString("https://api.github.com/users/octo");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer ghp-test");
        });
    }

    @ParameterizedTest
    @CsvSource({
        "401, 422, GitHub does not accept this token",
        "403, 422, GitHub does not let this token read octo",
        "404, 422, GitHub has no organization or person with the name octo",
        "429, 502, GitHub did not confirm this token",
        "503, 502, GitHub did not confirm this token",
    })
    void shouldSayWhyItRefusesAToken(int gitHub, int answer, String reason) {
        assertRefused(source(HttpStatus.valueOf(gitHub), "{}"), request(null), answer, reason);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"id\":42}", "not json"})
    void shouldNotTakeAnUnreadableAnswerForAConfirmation(String body) {
        assertRefused(source(HttpStatus.OK, body), request(null), 502, "GitHub did not confirm this token");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {" ", "https://github.com", "https://GitHub.com/"})
    void shouldReadGitHubWhenTheRequestNamesItOrNoServer(@Nullable String serverUrl) {
        var confirmed = source(HttpStatus.OK, "{\"id\":42,\"type\":\"User\"}").confirm(request(serverUrl));

        assertThat(confirmed.serverUrl()).isEqualTo("https://github.com");
    }

    /** Sync reads github.com only, so a token for another server must not go there. */
    @Test
    void shouldSendTheTokenNowhereWhenTheRequestNamesAnotherServer() {
        assertRefused(
                source(HttpStatus.OK, "{}"),
                request("https://github.example.com"),
                422,
                "Hephaestus reads GitHub only from https://github.com");

        assertThat(asked).isEmpty();
    }

    @Test
    void shouldRefuseAPersonWithoutAGitHubLinkAndAskGitHubNothing() {
        when(accounts.providerLinks("GITHUB")).thenReturn(List.of()).thenReturn(List.of("https://github.com"));
        var source = source(HttpStatus.OK, "{}");

        assertThatThrownBy(() -> source.requireLinkedPerson(null)).isInstanceOf(AccessForbiddenException.class);
        assertThatCode(() -> source.requireLinkedPerson(null)).doesNotThrowAnyException();

        assertThat(asked).isEmpty();
    }

    /** The start of the server confirms its token here too, without a signed-in person. */
    @Test
    void shouldConfirmATokenWithoutASignedInPerson() {
        source(HttpStatus.OK, "{\"id\":42,\"type\":\"User\"}").confirm(request(null));

        verifyNoInteractions(accounts);
    }

    /** {@code confirm} reads the login only, so an ID that a person sends must be refused before it. */
    @Test
    void shouldNotFindAnAccountByItsId() {
        assertThat(source(HttpStatus.OK, "{}").findsAccountById()).isFalse();
    }

    @Test
    void shouldConnectTheConfirmedAccount() {
        source(HttpStatus.OK, "{}")
                .attach(
                        12L,
                        new Confirmed("https://github.com", "octo", 42L, AccountType.ORG, null, List.of()),
                        "ghp-test");

        verify(connect).withToken(12L, new GitHubPatConfig(null), "octo", "ghp-test", "create-workspace-12");
    }

    private static void assertRefused(GitHubFirstSource source, Request request, int status, String reason) {
        assertThatThrownBy(() -> source.confirm(request))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode().value()).isEqualTo(status);
                    assertThat(refused.getReason()).startsWith(reason);
                });
    }

    private static Request request(@Nullable String serverUrl) {
        return new Request("octo", null, serverUrl, "ghp-test", null);
    }

    private GitHubFirstSource source(HttpStatus status, String body) {
        return new GitHubFirstSource(accounts, connect, WebClient.builder().exchangeFunction(request -> {
            asked.add(request);
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .build());
        }));
    }
}
