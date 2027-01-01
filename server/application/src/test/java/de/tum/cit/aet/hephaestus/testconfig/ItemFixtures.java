package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import java.util.List;
import java.util.Map;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

public final class ItemFixtures {
    private ItemFixtures() {}

    public static ItemSnapshotBuilder snapshot(ItemRef item, Map<String, String> state) {
        return snapshotBuilder().item(item).state(state);
    }

    @Builder(builderMethodName = "snapshotBuilder")
    private static ItemSnapshot buildSnapshot(
            ItemRef item,
            Map<String, String> state,
            @Nullable ItemVersion version,
            @Nullable WorkspaceConnectionRef integration,
            @Nullable List<RoleHolder> roles,
            @Nullable ItemLabel label) {
        var provider =
                integration == null ? new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 1L) : integration;
        return new ItemSnapshot(
                item,
                version == null ? new ItemVersion("v1", null) : version,
                provider,
                state,
                roles == null ? List.of() : roles,
                label == null
                        ? new ItemLabel(item.itemId(), "Work", "Work", "item", null, null, null, provider.kind())
                        : label);
    }

    @Builder(builderMethodName = "label")
    private static ItemLabel buildLabel(
            long itemId,
            @Nullable String label,
            String title,
            String noun,
            @Nullable Integer number,
            @Nullable String container,
            @Nullable String url,
            @Nullable IntegrationKind integration) {
        return new ItemLabel(itemId, label == null ? title : label, title, noun, number, container, url, integration);
    }
}
