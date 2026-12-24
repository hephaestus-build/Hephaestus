package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding.Reported;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

/** A connection that becomes active or resumes starts its sync by itself, so nothing here requests one. */
class GitHubInstallationReconcilerTest extends BaseUnitTest {

    private static final InstallationData INSTALLATION =
            new InstallationData(5001L, 99L, "acme", AccountType.ORGANIZATION, null, List.of());

    @Mock
    private GitHubAppTokenService appTokens;

    @Mock
    private GitHubInstallationBinding binding;

    @Mock
    private WorkspaceService workspaceService;

    @Test
    void shouldReleaseThePauseWhenTheInstallationIsActive() {
        reported(new Reported(false, 11L));

        start("null");

        verify(binding).reportSuspension(5001L, false);
        verify(workspaceService).updateAccountLogin(11L, "acme");
    }

    @Test
    void shouldReleaseThePauseWhenTheInstallationIsBoundToNoWorkspace() {
        reported(new Reported(false, null));

        start("null");

        verify(binding).reportSuspension(5001L, false);
        verifyNoInteractions(workspaceService);
    }

    @Test
    void shouldKeepThePauseWhenGitHubSuspendsTheInstallationDuringTheBind() {
        reported(new Reported(false, 11L));
        when(appTokens.isInstallationSuspended(5001L)).thenReturn(true);

        start("null");

        verify(binding, never()).reportSuspension(anyLong(), anyBoolean());
    }

    @Test
    void shouldKeepThePauseWhenGitHubDoesNotAnswerAgain() {
        reported(new Reported(false, 11L));
        when(appTokens.isInstallationSuspended(5001L)).thenThrow(new UncheckedIOException(new IOException("fixture")));

        start("null");

        verify(binding, never()).reportSuspension(anyLong(), anyBoolean());
        verify(workspaceService).updateAccountLogin(11L, "acme");
    }

    @Test
    void shouldOnlyPauseTheWorkspaceWhenTheInstallationIsSuspended() {
        start("\"2026-11-01T00:00:00Z\"");

        verify(binding).reportSuspension(5001L, true);
        verify(binding, never()).report(any(), any());
        verifyNoInteractions(workspaceService);
    }

    @Test
    void shouldStillPauseTheWorkspaceWhenTheAppCannotBeRecorded() {
        doThrow(new IllegalStateException("fixture")).when(binding).recordApp(5001L);

        start("\"2026-11-01T00:00:00Z\"");

        verify(binding).reportSuspension(5001L, true);
    }

    @Test
    void shouldChangeNothingWhenTheOrganizationIsFiltered() {
        reported(new Reported(true, null));

        start("null");

        verify(binding, never()).reportSuspension(anyLong(), anyBoolean());
        verifyNoInteractions(workspaceService);
    }

    @Test
    void shouldBindTheNextInstallationWhenOneFails() {
        when(binding.report(any(), any()))
                .thenThrow(new IllegalStateException("fixture"))
                .thenReturn(new Reported(false, 12L));

        start("null", "null");

        verify(workspaceService).updateAccountLogin(12L, "acme");
    }

    @Test
    void shouldBindTheInstallationsOfEveryPage() {
        when(binding.report(any(), any())).thenReturn(new Reported(false, 11L));

        start(github(installations(101), null));

        assertThat(boundInstallations())
                .containsExactlyElementsOf(
                        LongStream.rangeClosed(1, 101).boxed().toList());
    }

    @Test
    void shouldChangeNothingWhenALaterPageFails() {
        start(github(installations(101), 2));

        verifyNoInteractions(binding, workspaceService);
    }

    private List<Long> boundInstallations() {
        var bound = ArgumentCaptor.forClass(InstallationData.class);
        verify(binding, atLeastOnce()).report(bound.capture(), any());
        return bound.getAllValues().stream()
                .map(InstallationData::installationId)
                .toList();
    }

    private void reported(Reported reported) {
        when(binding.report(INSTALLATION, RepositorySelection.SELECTED)).thenReturn(reported);
    }

    /** The server start. GitHub lists one installation for each value of {@code suspended_at}. */
    private void start(String... suspendedAt) {
        start(github(
                Stream.of(suspendedAt).map(value -> installation(5001L, value)).toList(), null));
    }

    private void start(ExchangeFilterFunction github) {
        new GitHubInstallationReconciler(appTokens, binding, workspaceService, GitHubAppCallsFixture.over(github))
                .reconcile();
    }

    private static List<String> installations(int count) {
        return LongStream.rangeClosed(1, count)
                .mapToObj(id -> installation(id, "null"))
                .toList();
    }

    private static String installation(long id, String suspendedAt) {
        return """
                {"id": %d, "repository_selection": "selected", "suspended_at": %s,
                 "account": {"id": 99, "login": "acme", "type": "Organization"}}
                """.formatted(id, suspendedAt);
    }

    /** GitHub lists the installations in pages, 30 for each page unless the request asks for more, and at most 100. */
    private static ExchangeFilterFunction github(List<String> installations, @Nullable Integer failingPage) {
        return (request, _) -> {
            if (!request.url().getPath().endsWith("/installations"))
                return json("{\"id\":1,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}");
            var query = UriComponentsBuilder.fromUri(request.url()).build().getQueryParams();
            int size = Math.min(
                    100,
                    Integer.parseInt(
                            query.getOrDefault("per_page", List.of("30")).getFirst()));
            int page = Integer.parseInt(query.getOrDefault("page", List.of("1")).getFirst());
            if (failingPage != null && failingPage == page)
                return Mono.just(ClientResponse.create(HttpStatus.BAD_GATEWAY).build());
            return json(installations.stream()
                    .skip((page - 1L) * size)
                    .limit(size)
                    .collect(Collectors.joining(",", "[", "]")));
        };
    }

    private static Mono<ClientResponse> json(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build());
    }
}
