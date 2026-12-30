package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import org.junit.jupiter.api.Test;

class ScmToolPauseTest extends BaseUnitTest {
    private final SyncConnections connections = mock(SyncConnections.class);
    private final ScmToolPause pause = new ScmToolPause(connections);

    @Test
    void shouldPauseOnlyTheWorkOfARepositoryWhenTheProviderSuspendsTheAccess() {
        assertThat(pause.paused(item("scm.pull_request"))).isFalse();

        when(connections.providerSuspended(1, 8L)).thenReturn(true);

        assertThat(pause.paused(item("scm.pull_request"))).isTrue();
        assertThat(pause.paused(new ItemRef(1, 4, item("scm.pull_request").kind(), 3L, null, null, 9L, "GITHUB")))
                .isFalse();
        assertThat(pause.paused(item("slack.thread"))).isFalse();
        assertThat(pause.paused(item("outline.document"))).isFalse();
    }

    private static ItemRef item(String kind) {
        return new ItemRef(1, 2, new ItemKind(kind), 3L, null, null, 8L, "GITHUB");
    }
}
