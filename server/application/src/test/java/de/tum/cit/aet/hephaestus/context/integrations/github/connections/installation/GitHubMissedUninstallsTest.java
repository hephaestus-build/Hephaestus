package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.AppInstallations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubConnectionMetricNames;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

class GitHubMissedUninstallsTest extends BaseUnitTest {
    private static final long APP = 77L;

    private final GitHubApp app = mock(GitHubApp.class);
    private final AppInstallations github = mock(AppInstallations.class);
    private final StoredConnectionQuery connections = mock(StoredConnectionQuery.class);
    private final GitHubInstallationBinding binding = mock(GitHubInstallationBinding.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final GitHubMissedUninstalls uninstalls =
            new GitHubMissedUninstalls(app, github, connections, binding, meters);

    @BeforeEach
    void configuredApp() {
        when(app.isAppConfigured()).thenReturn(true);
        when(app.appId()).thenReturn(APP);
    }

    @Test
    void shouldTreatAnInstallationThatGitHubNoLongerHasLikeTheLostEvent() {
        connected(APP, 1, 2);
        listed(1L);
        gone(2);

        uninstalls.closeMissed();

        verify(binding).end(anyLong(), anyLong(), ArgumentMatchers.eq(2L));
        verify(binding, never()).end(anyLong(), anyLong(), ArgumentMatchers.eq(1L));
        assertThat(count("completed")).isEqualTo(1);
    }

    @Test
    void shouldKeepTheWorkspaceWhenOnlyTheListMissesTheInstallation() {
        connected(APP, 1);
        listed();
        when(github.exists(1)).thenReturn(true);

        uninstalls.closeMissed();

        verify(binding, never()).end(anyLong(), anyLong(), anyLong());
        assertThat(count("completed")).isEqualTo(1);
    }

    @Test
    void shouldNotJudgeAnInstallationOfAnotherOrAnUnknownApp() {
        connected(List.of(
                new GitHubAppConfig(1L, APP + 1, null), new GitHubAppConfig(2L, null), new GitHubPatConfig(null)));
        listed();
        gone(1, 2);

        uninstalls.closeMissed();

        verify(binding, never()).end(anyLong(), anyLong(), anyLong());
        verify(github, never()).exists(anyLong());
    }

    @Test
    void shouldCloseNothingWhenGitHubGivesNoAnswer() {
        connected(APP, 1, 2);
        when(github.ids()).thenThrow(new UncheckedIOException(new IOException("502")));
        uninstalls.closeMissed();

        listed();
        gone(1);
        when(github.exists(2)).thenThrow(new UncheckedIOException(new IOException("502")));
        uninstalls.closeMissed();

        verify(binding, never()).end(anyLong(), anyLong(), anyLong());
        assertThat(count("failed")).isEqualTo(2);
    }

    @Test
    void shouldBindEachWorkspaceThatUsesTheMissingInstallation() {
        connected(APP, 91, 91);
        listed();
        gone(91);
        doAnswer(call -> {
                    long workspace = call.getArgument(0);
                    assertThat(OrganizationJobs.currentWorkspace()).contains(workspace);
                    return null;
                })
                .when(binding)
                .end(anyLong(), anyLong(), anyLong());

        uninstalls.closeMissed();

        verify(binding).end(1L, 1L, 91L);
        verify(binding).end(2L, 2L, 91L);
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
    }

    @Test
    void shouldCloseAtMostATenthInOneRunAndReportTheRest() {
        long[] all = LongStream.rangeClosed(1, 29).toArray();
        connected(APP, all);
        listed();
        gone(all);

        uninstalls.closeMissed();

        verify(binding, times(2)).end(anyLong(), anyLong(), anyLong());
        assertThat(count("limited")).isEqualTo(1);
        assertThat(count("completed")).isZero();
    }

    @Test
    void shouldStillCloseTheOthersWhenOneCannotClose() {
        connected(APP, 1, 2, 3);
        listed();
        gone(1, 2, 3);
        doThrow(new IllegalStateException("locked")).when(binding).end(anyLong(), anyLong(), ArgumentMatchers.eq(1L));

        uninstalls.closeMissed();

        verify(binding).end(anyLong(), anyLong(), ArgumentMatchers.eq(2L));
        verify(binding, never()).end(anyLong(), anyLong(), ArgumentMatchers.eq(3L));
        assertThat(count("failed")).isEqualTo(1);
        assertThat(count("limited")).isEqualTo(1);
    }

    @Test
    void shouldNotAskGitHubWithoutAnApp() {
        when(app.isAppConfigured()).thenReturn(false);

        uninstalls.closeMissed();

        verify(github, never()).ids();
        assertThat(count("failed")).isZero();
    }

    private void connected(long appId, long... installationIds) {
        connected(LongStream.of(installationIds)
                .mapToObj(id -> new GitHubAppConfig(id, appId, null))
                .toList());
    }

    /** One workspace for each of the settings. */
    private void connected(List<? extends ConnectionConfig> settings) {
        when(connections.findActiveWorkspaceIds(IntegrationKind.GITHUB))
                .thenReturn(LongStream.rangeClosed(1, settings.size()).boxed().toList());
        for (int i = 0; i < settings.size(); i++) {
            long id = i + 1L;
            var token = new ConnectionFencingToken(id, IntegrationKind.GITHUB, 1, 1);
            when(connections.active(id, IntegrationKind.GITHUB))
                    .thenReturn(
                            List.of(new StoredConnection(id, token, true, settings.get(i), false, null, false, null)));
        }
    }

    private void listed(Long... installationIds) {
        doReturn(List.of(installationIds)).when(github).ids();
    }

    private void gone(long... installationIds) {
        for (long id : installationIds) when(github.exists(id)).thenReturn(false);
    }

    private double count(String result) {
        return meters.get(GitHubConnectionMetricNames.UNINSTALL_CHECKS)
                .tag("result", result)
                .counter()
                .count();
    }
}
