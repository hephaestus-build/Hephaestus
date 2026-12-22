package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries.ConnectedInstallation;
import de.tum.cit.aet.hephaestus.connections.spi.ProvisioningListener;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.work.scm.github.metrics.GitHubMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubMissedUninstallsTest extends BaseUnitTest {
    private static final long APP = 77L;

    private final GitHubAppTokenService tokens = mock(GitHubAppTokenService.class);
    private final ConnectionQueries connections = mock(ConnectionQueries.class);
    private final ProvisioningListener provisioning = mock(ProvisioningListener.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final GitHubMissedUninstalls uninstalls =
            new GitHubMissedUninstalls(tokens, connections, provisioning, meters);

    @BeforeEach
    void configuredApp() {
        when(tokens.isConfigured()).thenReturn(true);
        when(tokens.getConfiguredAppId()).thenReturn(APP);
    }

    @Test
    void shouldTreatAnInstallationThatGitHubNoLongerHasLikeTheLostEvent() {
        connected(APP, 1, 2);
        listed(1);
        gone(2);

        uninstalls.closeMissed();

        verify(provisioning).onInstallationDeleted(2L);
        verify(provisioning, never()).onInstallationDeleted(1L);
        assertThat(count("completed")).isEqualTo(1);
    }

    @Test
    void shouldKeepTheWorkspaceWhenOnlyTheListMissesTheInstallation() {
        connected(APP, 1);
        listed();
        when(tokens.installation(1)).thenReturn(installation(1));

        uninstalls.closeMissed();

        verify(provisioning, never()).onInstallationDeleted(any());
        assertThat(count("completed")).isEqualTo(1);
    }

    @Test
    void shouldNotJudgeAnInstallationOfAnotherOrAnUnknownApp() {
        when(connections.findConnectedInstallations())
                .thenReturn(List.of(new ConnectedInstallation(1, APP + 1), new ConnectedInstallation(2, null)));
        listed();
        gone(1, 2);

        uninstalls.closeMissed();

        verify(provisioning, never()).onInstallationDeleted(any());
        verify(tokens, never()).installation(anyLong());
    }

    @Test
    void shouldCloseNothingWhenGitHubGivesNoAnswer() {
        connected(APP, 1, 2);
        when(tokens.installations()).thenThrow(new UncheckedIOException(new IOException("502")));
        uninstalls.closeMissed();

        listed();
        gone(1);
        when(tokens.installation(2)).thenThrow(new UncheckedIOException(new IOException("502")));
        uninstalls.closeMissed();

        verify(provisioning, never()).onInstallationDeleted(any());
        assertThat(count("failed")).isEqualTo(2);
    }

    @Test
    void shouldCloseAtMostATenthInOneRunAndReportTheRest() {
        long[] all = LongStream.rangeClosed(1, 29).toArray();
        connected(APP, all);
        listed();
        gone(all);

        uninstalls.closeMissed();

        verify(provisioning, times(2)).onInstallationDeleted(any());
        assertThat(count("limited")).isEqualTo(1);
        assertThat(count("completed")).isZero();
    }

    @Test
    void shouldStillCloseTheOthersWhenOneCannotClose() {
        connected(APP, 1, 2, 3);
        listed();
        gone(1, 2, 3);
        doThrow(new IllegalStateException("locked")).when(provisioning).onInstallationDeleted(1L);

        uninstalls.closeMissed();

        verify(provisioning).onInstallationDeleted(2L);
        verify(provisioning, never()).onInstallationDeleted(3L);
        assertThat(count("failed")).isEqualTo(1);
        assertThat(count("limited")).isEqualTo(1);
    }

    @Test
    void shouldNotAskGitHubWithoutAnApp() {
        when(tokens.isConfigured()).thenReturn(false);

        uninstalls.closeMissed();

        verify(tokens, never()).installations();
        assertThat(count("failed")).isZero();
    }

    private void connected(@Nullable Long appId, long... installationIds) {
        when(connections.findConnectedInstallations())
                .thenReturn(LongStream.of(installationIds)
                        .mapToObj(id -> new ConnectedInstallation(id, appId))
                        .toList());
    }

    private void listed(long... installationIds) {
        Stream<AppInstallation> installations =
                LongStream.of(installationIds).mapToObj(GitHubMissedUninstallsTest::installation);
        doReturn(installations.toList()).when(tokens).installations();
    }

    private void gone(long... installationIds) {
        for (long id : installationIds) {
            when(tokens.installation(id)).thenThrow(new InstallationNotFoundException(id));
        }
    }

    private static AppInstallation installation(long id) {
        return new AppInstallation(id, "Organization", null, null, null);
    }

    private double count(String result) {
        return meters.get(GitHubMetrics.GITHUB_UNINSTALL_CHECKS_TOTAL)
                .tag("result", result)
                .counter()
                .count();
    }
}
