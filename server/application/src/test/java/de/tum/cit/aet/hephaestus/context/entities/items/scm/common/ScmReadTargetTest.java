package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubReadTarget;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabReadTarget;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScmReadTargetTest extends BaseUnitTest {
    @Test
    void keepsProviderReadsAndLimitsOnTheDeliveryConnection() {
        var sources = mock(RepositorySources.class);
        var gitlab = mock(GitLabCalls.class);
        var github = mock(GitHubCalls.class);
        when(sources.serverIds(1L)).thenReturn(Map.of(2L, 10L, 3L, 11L));

        WorkReadTarget.withConnection(1L, 3L, () -> {
            assertThat(ScmReadTarget.serverId(sources, 1L, IntegrationKind.GITLAB))
                    .contains(11L);
            GitLabReadTarget.access(gitlab, 1L);
            ScmReadTarget.limit(gitlab, 1L);
            assertThatThrownBy(() -> GitLabReadTarget.access(gitlab, 4L)).isInstanceOf(ConnectionEndedException.class);
            assertThatThrownBy(() -> WorkReadTarget.withConnection(1L, 2L, () -> true))
                    .isInstanceOf(ConnectionEndedException.class);
            return true;
        });
        WorkReadTarget.withConnection(1L, 2L, () -> {
            GitHubReadTarget.access(github, 1L);
            return ScmReadTarget.limit(github, 1L);
        });

        assertThat(WorkReadTarget.connectionId(1L)).isNull();
        verify(gitlab).ofWorkspace(1L, 3L);
        verify(gitlab).limitOf(1L, 3L);
        verify(github).ofWorkspace(1L, 2L);
        verify(github).limitOf(1L, 2L);
        verifyNoMoreInteractions(github, gitlab);
    }
}
