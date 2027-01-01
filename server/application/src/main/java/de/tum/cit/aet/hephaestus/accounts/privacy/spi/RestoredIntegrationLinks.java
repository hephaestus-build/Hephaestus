package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** A backup can restore links that predate a restriction, even after the connection was removed. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class RestoredIntegrationLinks implements RestrictedRowRepair {
    private final PersonDataRows operations;
    private final List<IntegrationTables> integrations;
    private final ErasureRequestRows requests;
    private final TransactionTemplate transactions;
    private final OwnerScope owners;

    @Override
    public int repairAll() {
        var links = integrations.stream()
                .flatMap(catalog -> catalog.tables().stream())
                .filter(table -> table.owner() == IntegrationTable.Owner.LINK)
                .flatMap(table -> table.stores().stream())
                .toList();
        if (links.isEmpty()) return 0;
        int repaired = 0;
        for (var type : IdentityProviderType.values()) {
            for (var identity : requests.erased(type)) {
                if (Boolean.TRUE.equals(transactions.execute(status -> repair(identity, links)))) repaired++;
            }
        }
        return repaired;
    }

    private boolean repair(PersonIdentity identity, List<PersonDataCatalog.Store> links) {
        var scope = new PersonScope(null, List.of(identity), List.of());
        owners.ofPerson(scope.accountId(), scope.identities());
        var held = requests.held(identity);
        if (held.everyRow()) return false;
        boolean changed = false;
        for (var store : links) {
            var frozen = held.frozen().getOrDefault(store.store(), Set.of());
            var extra = operations.select(store, scope).rows().stream()
                    .filter(row -> !frozen.contains(row))
                    .toList();
            if (extra.isEmpty()) continue;
            if (operations.erase(store, new PersonDataSelection(extra), scope) != extra.size())
                throw new IllegalStateException("Could not remove restored links");
            changed = true;
        }
        return changed;
    }
}
