package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.connection;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.internal;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.item;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.shared;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
record FigmaData(IntegrationRows rows) implements IntegrationTables {
    @Override
    public List<IntegrationTable> tables() {
        return List.of(
                connection(
                        "figma.selection", internal("id", "scope", "workspace_visible", "synced_at"), shared("name")),
                item(
                        "figma.file",
                        internal(
                                "selection_id",
                                "revision",
                                "editor_type",
                                "last_touched_at",
                                "version",
                                "reported_version"),
                        rows.role("figma_file_author", "version_author_subject")
                                .disclose(
                                        "The version identifies the design the person saved.",
                                        "item_id",
                                        "version",
                                        "last_touched_at"),
                        shared("name")),
                rows.linked(
                        "figma.member_grant",
                        List.of(
                                "id",
                                "lifecycle",
                                "revision",
                                "state_hash",
                                "state_expires_at",
                                "credentials_encrypted",
                                "key_version",
                                "renewing_until"),
                        "workspace_id",
                        "connection_id"),
                rows.linked(
                        "figma.file_access",
                        List.of("figma_user_id"),
                        "workspace_id",
                        "connection_id",
                        "item_id",
                        "expires_at"));
    }
}
