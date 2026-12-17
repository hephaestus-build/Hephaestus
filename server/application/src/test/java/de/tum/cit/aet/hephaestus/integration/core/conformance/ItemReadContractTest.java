package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.integration.core.spi.SourceReadAudience;
import org.junit.jupiter.api.Test;

/** A live installation alone never entitles a reader to an item. */
abstract class ItemReadContractTest extends ConnectedManifestContractTest {
    record Read(ItemSourceAccess access, ItemKind kind, Runnable withdraw) {}

    abstract Read readableItem(Connection connection);

    @Test
    void shouldRecheckItemAccessForBothAudiencesWhileTheConnectionRemainsActive() {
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

        read.withdraw().run();

        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        for (var audience : SourceReadAudience.values()) {
            assertThat(read.access().permits(item, purpose, audience))
                    .as("%s", audience)
                    .isFalse();
        }
    }
}
