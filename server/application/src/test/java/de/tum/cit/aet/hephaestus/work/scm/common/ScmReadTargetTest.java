package de.tum.cit.aet.hephaestus.work.scm.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScmReadTargetTest extends BaseUnitTest {
    @Test
    void keepsProviderReadsAndLimitsOnTheDeliveryConnection() {
        var sources = mock(RepositorySources.class);
        var gitlab = mock(GitLabCalls.class);
        var github = mock(GitHubCalls.class);
        when(sources.providerIds(1L)).thenReturn(Map.of(2L, 10L, 3L, 11L));

        ScmReadTarget.duringDelivery(1L, 3L, () -> {
            assertThat(ScmReadTarget.providerId(sources, 1L, IntegrationKind.GITLAB))
                    .contains(11L);
            ScmReadTarget.access(gitlab, 1L);
            ScmReadTarget.limit(gitlab, 1L);
            assertThatThrownBy(() -> ScmReadTarget.access(gitlab, 4L)).isInstanceOf(ConnectionEndedException.class);
            assertThatThrownBy(() -> ScmReadTarget.duringDelivery(1L, 2L, () -> true))
                    .isInstanceOf(ConnectionEndedException.class);
            return true;
        });
        ScmReadTarget.duringDelivery(1L, 2L, () -> {
            ScmReadTarget.access(github, 1L);
            return ScmReadTarget.limit(github, 1L);
        });

        assertThat(ScmReadTarget.connectionId(1L)).isNull();
        verify(gitlab).ofWorkspace(1L, 3L);
        verify(gitlab).limitOf(1L, 3L);
        verify(github).ofWorkspace(1L, 2L);
        verify(github).limitOf(1L, 2L);
        verifyNoMoreInteractions(github, gitlab);
    }
}
