package de.tum.cit.aet.hephaestus.operations.productfeedback.adapter;

import de.tum.cit.aet.hephaestus.ai.usage.contract.ReportDrafts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReportPersonalSources implements ReportDrafts {
    private final NamedParameterJdbcTemplate jdbc;

    @Override
    @WorkspaceAgnostic("The person's drafts include reports from all their workspaces and reports without one")
    public Set<UUID> draftIds(long accountId) {
        var drafts = jdbc.query(
                "SELECT id FROM product_feedback WHERE account_id=:account",
                Map.of("account", accountId),
                (row, n) -> Objects.requireNonNull(row.getObject(1, UUID.class)));
        return Set.copyOf(drafts);
    }
}
