package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmissionPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;

class StoredWorkReadsTest extends BaseUnitTest {
    private static final ItemKind KIND = new ItemKind("github.issue");
    private static final ItemRef ITEM = new ItemRef(1, 2, KIND, null);

    private final ItemReaders connections = mock();
    private final ObjectProvider<SubmissionPins> submissions = mock();
    private final SyncConnections pauses = mock();
    private final StoredWorkReads stored = new StoredWorkReads(connections, submissions, pauses);

    @Test
    void rejectsAnotherProviderEvenIfItCouldReadTheSameKind() {
        WorkRead<?> other = mock();
        when(connections.installed()).thenReturn(Map.of("gitlab", other));
        assertThatThrownBy(() -> stored.require(ITEM)).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void selectsOnlyTheReaderOfTheExactWork() {
        WorkRead<?> github = mock();
        WorkPins pins = mock();
        when(connections.installed()).thenReturn(Map.of("github", github));
        when(github.pins()).thenReturn(pins);
        when(pins.supports(ITEM)).thenReturn(false, true);
        assertThatThrownBy(() -> stored.require(ITEM)).isInstanceOf(ItemCaptureException.class);
        assertThat(stored.require(ITEM)).isSameAs(pins);
    }

    @Test
    void aSubmissionNeedsNoConnection() {
        var item = new ItemRef(1, 4, new ItemKind(ItemKind.CAPTURED_BOARD), null);
        SubmissionPins board = mock();
        when(submissions.getIfAvailable()).thenReturn(board);
        when(board.supports(item)).thenReturn(true);
        assertThat(stored.require(item)).isSameAs(board);
        verifyNoInteractions(connections);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"github.pull_request", "gitlab.merge_request", "slack.thread", "outline.document", "figma.file"})
    void pausesTheWorkOfThePausedConnectionInEveryTool(String kind) {
        var item = new ItemRef(1, 2, new ItemKind(kind), 8L);
        when(connections.installed()).thenReturn(Map.of());
        assertThat(stored.paused(item)).isFalse();

        when(pauses.paused(1, 8L)).thenReturn(true);

        assertThat(stored.paused(item)).isTrue();
        assertThat(stored.paused(new ItemRef(1, 2, item.kind(), 9L)))
                .as("the work of another connection")
                .isFalse();
        assertThat(stored.paused(new ItemRef(1, 2, item.kind(), null)))
                .as("work without a connection")
                .isFalse();
    }

    @Test
    void pausesAnItemThatOnlyItsToolHolds() {
        WorkRead<?> slack = mock();
        WorkPins pins = mock();
        var thread = new ItemRef(1, 2, new ItemKind("slack.thread"), 8L);
        when(connections.installed()).thenReturn(Map.of("slack", slack));
        when(slack.pins()).thenReturn(pins);
        when(pins.supports(thread)).thenReturn(true);
        when(slack.paused(thread)).thenReturn(true);

        assertThat(stored.paused(thread)).isTrue();
    }
}
