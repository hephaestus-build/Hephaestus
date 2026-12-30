package de.tum.cit.aet.hephaestus.work.integrations.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OutlineDocumentImportsAdapter implements SourceItems.DocumentImports {
    private final NamedParameterJdbcTemplate jdbc;

    @Override
    @WorkspaceAgnostic("Personal export and erasure follow the person's document ids across workspaces")
    public List<Long> itemIds(Collection<Long> documentIds) {
        if (documentIds.isEmpty()) return List.of();
        // Another document adapter can use the same local numbers. A closed connection still owns its imports.
        return jdbc.query(
                """
                SELECT i.id FROM outline_document d JOIN item i
                  ON i.workspace_id=d.workspace_id AND i.connection_id=d.connection_id AND i.source_id=d.id
                WHERE i.source_tool='OUTLINE' AND i.kind='docs.document' AND d.id=ANY(:ids)
                """, Map.of("ids", new SqlArrayValue("bigint", documentIds.toArray())), (row, index) -> row.getLong(1));
    }
}
