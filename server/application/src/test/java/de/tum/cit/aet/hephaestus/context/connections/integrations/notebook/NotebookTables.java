package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTables;
import java.util.List;

public record NotebookTables(IntegrationRows rows) implements IntegrationTables {
    @Override
    public List<IntegrationTable> tables() {
        return List.of(IntegrationTable.item(
                "notebook.note",
                IntegrationTable.internal("note_id", "revision", "published"),
                rows.author("notebook_note", "author_subject", "body", "events")));
    }
}
