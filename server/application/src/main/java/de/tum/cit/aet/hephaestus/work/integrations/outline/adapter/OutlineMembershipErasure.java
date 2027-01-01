package de.tum.cit.aet.hephaestus.work.integrations.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** A backup can restore memberships that predate a restriction, also for a disconnected server. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class OutlineMembershipErasure implements RestrictedRowRepair {
    private final OutlineData catalog;
    private final ErasureRequestRows requests;
    private final TransactionTemplate transactions;
    private final OwnerScope owners;

    @Override
    public int repairAll() {
        int repaired = 0;
        for (var identity : requests.erased(IdentityProviderType.OUTLINE)) {
            var scope = new PersonScope(null, List.of(identity), List.of());
            if (Boolean.TRUE.equals(transactions.execute(status -> repair(identity, scope)))) repaired++;
        }
        return repaired;
    }

    private boolean repair(PersonIdentity identity, PersonScope scope) {
        owners.ofPerson(scope.accountId(), scope.identities());
        var held = requests.held(identity);
        if (held.everyRow()) return false;
        boolean changed = false;
        var linked = catalog.tables().stream()
                .filter(table -> table.owner() == IntegrationTable.Owner.LINK)
                .map(IntegrationTable::table)
                .toList();
        for (var contributor : catalog.contributors()) {
            if (!(contributor instanceof PersonDataCatalog.Store store) || !linked.contains(store.store())) continue;
            var frozen = held.frozen().getOrDefault(store.store(), Set.of());
            var extra = store.select(scope).rows().stream()
                    .filter(row -> !frozen.contains(row))
                    .toList();
            if (extra.isEmpty()) continue;
            if (store.erase(new PersonDataSelection(extra), scope) != extra.size())
                throw new IllegalStateException("Could not remove restored memberships");
            changed = true;
        }
        return changed;
    }
}
