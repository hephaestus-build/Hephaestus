package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;

/** Always registered, including when an integration cannot connect or sync. */
public interface IntegrationTables extends PersonDataCatalog.WorkStores, PersonDataCatalog.ProviderStores {
    List<IntegrationTable> tables();

    @Override
    default List<ProviderTable> providerTables() {
        return tables().stream().map(IntegrationTable::physical).toList();
    }

    @Override
    default List<PersonDataContributor> contributors() {
        return List.copyOf(
                tables().stream().flatMap(table -> table.stores().stream()).toList());
    }
}
