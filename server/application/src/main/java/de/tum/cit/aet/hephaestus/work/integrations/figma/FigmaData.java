package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable.child;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable.connection;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable.internal;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable.item;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable.shared;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
record FigmaData(IntegrationRows rows) implements IntegrationTables {
    @Override
    public List<IntegrationTable> tables() {
        return List.of(
                connection("figma.selection", internal("scope", "workspace_visible")),
                item("figma.file", internal("selection_id", "revision", "editor_type", "last_touched_at", "version"), shared("name")),
                child("figma.file_access", rows.participant("figma_file_reader", "reader_subject")
                        .disclose("The reader can see which confirmation expires.", "item_id", "expires_at")));
    }
}
