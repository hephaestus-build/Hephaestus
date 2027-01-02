package de.tum.cit.aet.hephaestus.context.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure.Reason;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SourceDependencyErasureTest {
    private final List<Object> events = new ArrayList<>();
    private final SourceDependencyErasure erasure = new SourceDependencyErasure(events::add);
    private final WorkspaceConnectionRef connection = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 1, null, 31);

    @Test
    void requiresTheConnectionForDocumentErasureAndAcceptsOnlyWorkspaceItemIds() {
        var ids = List.of(9L);
        assertThatThrownBy(() -> erasure.erase(1, DocumentEvents.DOCUMENT, ids, Reason.DELETED_AT_TOOL))
                .isInstanceOf(IllegalArgumentException.class);
        erasure.eraseDocuments(connection, ids, Reason.DELETED_AT_TOOL);
        assertThat(events).containsExactly(new SourceErased(1, SourceDependencies.item(1, 9)));
    }

    @Test
    void retiresEachExpiredThreadOnceInThisWorkspace() {
        erasure.erase(1, ThreadEvents.THREAD, List.of(10L, 9L, 9L), Reason.TOO_OLD);
        assertThat(events)
                .containsExactly(
                        new SourceErased(1, SourceDependencies.item(1, 9)),
                        new SourceErased(1, SourceDependencies.item(1, 10)));
    }

    @Test
    void shouldNameTheDisconnectedImportEvenAfterTheMirrorIsGone() {
        assertThat(erasure.rows()).isEqualTo(ConnectionDataErasure.Rows.DERIVED);
        assertThat(erasure.covers(connection.kind())).isTrue();
        assertThat(erasure.covers(IntegrationKind.FIGMA)).isTrue();
        assertThat(erasure.erase(connection)).isEqualTo(ErasureProgress.DONE);
        assertThat(events)
                .containsExactly(new SourceErased(
                        1,
                        SourceDependencies.connection(1, 31, connection.kind().name())));
    }
}
