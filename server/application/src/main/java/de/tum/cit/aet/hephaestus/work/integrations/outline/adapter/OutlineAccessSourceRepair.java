package de.tum.cit.aet.hephaestus.work.integrations.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlinePersonSubjects;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A restored database can hold a list of who can open a collection that is older than an erasure. This takes each erased
 * person out of it before recovery opens access, also while Outline is off and no sync replaces the list.
 *
 * <p>A row that an unfinished request froze stays that request's to erase, so its receipt stays true.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Erasure restrictions are instance-wide: the repair covers the collections of every workspace")
class OutlineAccessSourceRepair implements RestrictedRowRepair {
    private final OutlineAccessSourcePersonData lists;
    private final ErasureRequestRows requests;
    private final TransactionTemplate transactions;

    OutlineAccessSourceRepair(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            OutlinePersonSubjects subjects,
            ErasureRequestRows requests,
            PlatformTransactionManager transactions) {
        this.lists = new OutlineAccessSourcePersonData(jdbc, mapper, subjects);
        this.requests = requests;
        this.transactions = new TransactionTemplate(transactions);
    }

    @Override
    public int repairAll() {
        int repaired = 0;
        for (var identity : requests.erased(IdentityProviderType.OUTLINE)) {
            if (Boolean.TRUE.equals(transactions.execute(status -> repair(identity)))) repaired++;
        }
        return repaired;
    }

    private boolean repair(PersonIdentity identity) {
        var scope = new PersonScope(null, List.of(identity), List.of());
        if (lists.select(scope).rows().isEmpty()) return false;
        var held = requests.held(identity);
        if (held.everyRow()) return false;
        var frozen = held.frozen().getOrDefault(lists.store(), Set.of()).stream()
                .map(OutlineAccessSourceRepair::entry)
                .collect(Collectors.toSet());
        var rows = lists.select(scope).rows().stream()
                .filter(row -> !frozen.contains(entry(row)))
                .toList();
        if (rows.isEmpty()) return false;
        if (lists.erase(new PersonDataSelection(rows), scope) != rows.size())
            throw new IllegalStateException(
                    "An erased person is still in a list of who can open an Outline collection");
        return true;
    }

    /** The erasure of a key takes out every way of the person into the collection, whatever ways the key names. */
    private static Map<String, String> entry(RowKey row) {
        return Map.of(
                "id",
                Objects.requireNonNull(row.columns().get("id")),
                "subject",
                Objects.requireNonNull(row.columns().get("subject")));
    }
}
