package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OutlineDocumentImportsAdapter implements SourceItems.DocumentImports {
    private final JdbcClient jdbc;

    @Override
    @WorkspaceAgnostic("The policy of the bound workspace limits the ids, which come from every workspace of a person")
    public List<Long> itemIds(Collection<Long> documentIds) {
        if (documentIds.isEmpty()) return List.of();
        // Another document adapter can use the same local numbers. A closed connection still owns its imports.
        return jdbc.sql("""
                SELECT i.id FROM outline.document d JOIN item i
                  ON i.workspace_id=d.workspace_id AND i.id=d.item_id
                WHERE i.source_tool='OUTLINE' AND i.kind='outline.document' AND d.id=ANY(:ids)
                """)
                .param("ids", new SqlArrayValue("bigint", documentIds.toArray()))
                .query((row, index) -> row.getLong(1))
                .list();
    }
}
