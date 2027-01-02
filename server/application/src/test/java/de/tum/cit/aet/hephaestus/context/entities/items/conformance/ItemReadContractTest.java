package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A live installation alone never entitles a reader to an item. */
abstract class ItemReadContractTest extends ConnectedManifestContractTest {
    enum Denial {
        ITEM_WITHDRAWN,
        DISCONNECTED,
        FOREIGN_INSTANCE,
        OTHER_WORKSPACE
    }

    record Read(ItemSourceAccess access, ItemKind kind, Consumer<Denial> restrict, Runnable assertNoWrite) {}

    abstract Read readableItem(Connection connection);

    @ParameterizedTest
    @EnumSource(Denial.class)
    void shouldRecheckEachBoundaryForBothAudiences(Denial denial) {
        var connection = activeConnection(11L);
        var read = readableItem(connection);
        var item = new ItemRef(WORKSPACE, 17L, read.kind(), connection.getId());
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        // One reader can serve more than one tool. Each manifest declares its own native kinds.
        var tool = manifest();
        assertThat(read.access().kinds().stream()
                        .filter(kind -> tool.kind().name().equals(kind.sourceTool())))
                .containsExactlyInAnyOrderElementsOf(tool.reviewContribution().observes());
        for (var audience : SourceReadAudience.values()) {
            assertThat(read.access().permits(item, purpose, audience))
                    .as("%s", audience)
                    .isTrue();
        }

        if (denial == Denial.DISCONNECTED) {
            ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        }
        read.restrict().accept(denial);
        long workspace = denial == Denial.OTHER_WORKSPACE ? WORKSPACE + 1 : WORKSPACE;
        var denied = new ItemRef(workspace, 17L, read.kind(), connection.getId());
        for (var audience : SourceReadAudience.values()) {
            assertThat(read.access().permits(denied, purpose, audience))
                    .as("%s for %s", denial, audience)
                    .isFalse();
        }
        read.assertNoWrite().run();
        assertThat(connection.getWorkspaceId()).isEqualTo(WORKSPACE);
    }
}
