package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.context.integrations.figma.declaration.FigmaManifest;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaReadFixture;
import de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress.FigmaWebhookFixture;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FigmaManifestContractTest extends ReadOnlyManifestContractTest implements EventIntakeContract {

    @Override
    public IntegrationManifest manifest() {
        return new FigmaManifest();
    }

    @Override
    protected List<ItemDescriptor> descriptors() {
        return List.of(new FigmaFileDescriptor(), new CapturedBoardDescriptor());
    }

    @Override
    public Webhook webhook() {
        return new Webhook(FigmaWebhookFixture.parser(), "figma.22.FILE_UPDATE", "file");
    }

    @Override
    ConnectionConfig config() {
        return new FigmaConfig(UUID.randomUUID(), "writer", false, null);
    }

    @Override
    String origin() {
        return FigmaApi.ORIGIN.toASCIIString();
    }

    @Override
    Read readableItem(Connection connection) {
        var file = new FigmaReadFixture();
        return new Read(
                file.reader(connection, 17L),
                FigmaFileDescriptor.FILE,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN -> file.withdraw();
                        case FOREIGN_INSTANCE -> file.changeServer();
                        case DISCONNECTED, OTHER_WORKSPACE -> {
                            // The connection or workspace changed in the contract.
                        }
                    }
                },
                file::assertNoWrite);
    }

    @Test
    void shouldKeepDesignVersionsSeparateFromSubmittedBoards() {
        var registry = new IntegrationManifestRegistry(List.of(manifest()));
        var figma = registry.manifestFor(IntegrationKind.FIGMA).orElseThrow();
        assertThat(figma.kind().family()).isEqualTo(IntegrationFamily.SUBMISSION);
        assertThat(IntegrationKind.of(IdentityProviderType.FIGMA)).isEqualTo(figma.kind());
        assertThat(figma.reviewContribution().observes()).containsExactly(FigmaFileDescriptor.FILE);
        assertThat(registry.kind(FigmaFileDescriptor.FILE).orElseThrow().events())
                .containsOnlyKeys(EventType.NEW_VERSION);
        assertThat(new FigmaFileDescriptor().reviewable()).isTrue();
        assertThat(figma.submittedKinds()).containsExactly(CapturedBoardDescriptor.BOARD);
    }
}
