package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.node.JsonNodeFactory;

/** One head and two earlier revisions, one of which still has a discussion. */
public record ChangeCopies(ArtifactRecords records, ItemRef item) {
    public void verifyRelease() {
        var old = capture("b");
        var discussed = capture("a");
        long workspace = item.workspaceId();
        records.releaseSupersededChanges(workspace, 20);
        assertThat(records.opened(workspace, "WORK", old)).hasSize(1);
        var head = capture("c");
        records.releaseSupersededChanges(workspace, 20);
        assertThat(records.opened(workspace, "WORK", old)).isEmpty();
        assertThat(records.opened(workspace, "WORK", discussed)).hasSize(1);
        assertThat(records.opened(workspace, "WORK", head)).hasSize(1);
    }

    private UUID capture(String version) {
        long workspace = item.workspaceId();
        var id = UUID.randomUUID();
        // The address is written as ChangeInventory writes it, so that the queries on its JSON read the stored form.
        var address = JsonNodeFactory.instance.objectNode();
        address.set(
                "address",
                EvidenceService.JSON.valueToTree(Address.item(item.kind().value(), Long.toString(item.itemId()))
                        .parts(PartType.CHANGED_FILE)
                        .at(version.repeat(40))));
        var metadata =
                new ArtifactIndex.Metadata("input", "inventory", address, 42, List.of(), List.of("source"), null);
        assertThat(records.begin(workspace, id.toString(), id, null, metadata)).isTrue();
        assertThat(records.publish(workspace, id, "version")).isTrue();
        records.recordRead(
                workspace, id, "WORK", id, id.toString(), address, Objects.requireNonNull(item.connectionId()));
        return id;
    }
}
