package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SourceReadAudience;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A live installation alone never entitles a reader to an item. */
abstract class ItemReadContractTest extends ConnectedManifestContractTest {
    enum Denial {
        ITEM_WITHDRAWN,
        SUSPENDED,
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
        var item = new ItemRef(WORKSPACE, 17L, read.kind(), SOURCE, null, null);
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        assertThat(read.access().kinds())
                .isEqualTo(manifest().reviewContribution().observes());
        for (var audience : SourceReadAudience.values()) {
            assertThat(read.access().permits(item, purpose, audience))
                    .as("%s", audience)
                    .isTrue();
        }

        if (denial == Denial.SUSPENDED) {
            ConnectionFixtures.reachState(connection, IntegrationState.SUSPENDED, "test");
        }
        read.restrict().accept(denial);
        long workspace = denial == Denial.OTHER_WORKSPACE ? WORKSPACE + 1 : WORKSPACE;
        var denied = new ItemRef(workspace, 17L, read.kind(), SOURCE, null, null);
        for (var audience : SourceReadAudience.values()) {
            assertThat(read.access().permits(denied, purpose, audience))
                    .as("%s for %s", denial, audience)
                    .isFalse();
        }
        read.assertNoWrite().run();
        assertThat(connection.getWorkspace().getId()).isEqualTo(WORKSPACE);
    }
}
