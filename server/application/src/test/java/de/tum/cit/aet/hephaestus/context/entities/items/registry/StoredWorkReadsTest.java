package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmissionPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class StoredWorkReadsTest extends BaseUnitTest {
    private static final ItemKind KIND = new ItemKind("github.issue");
    private static final ItemRef ITEM = new ItemRef(1, 2, KIND, null);

    private final ItemReaders connections = mock();
    private final ObjectProvider<SubmissionPins> submissions = mock();
    private final StoredWorkReads stored = new StoredWorkReads(connections, submissions);

    @Test
    void rejectsAnotherProviderEvenIfItCouldReadTheSameKind() {
        WorkRead<?, ?, ?> other = mock();
        when(connections.installed()).thenReturn(Map.of("gitlab", other));
        assertThatThrownBy(() -> stored.require(ITEM)).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void selectsOnlyTheReaderOfTheExactWork() {
        WorkRead<?, ?, ?> github = mock();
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
}
