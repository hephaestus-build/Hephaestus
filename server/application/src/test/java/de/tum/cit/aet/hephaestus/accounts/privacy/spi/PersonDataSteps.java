package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Calls a store of personal data as a step of a person's request does: in a transaction that binds the person, and
 * through {@link PersonDataRows}, which admits the person's rows of every workspace.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PersonDataSteps {
    private final ObjectProvider<PersonDataRows> rows;
    private final ObjectProvider<OwnerScope> owners;
    private final TransactionTemplate transactions;

    public PersonDataSteps(
            ObjectProvider<PersonDataRows> rows,
            ObjectProvider<OwnerScope> owners,
            TransactionTemplate transactions,
            FixtureSql fixtureSql) {
        this.rows = rows;
        this.owners = owners;
        this.transactions = fixtureSql.asCaller(transactions);
    }

    public List<PersonDataContributor> of(PersonDataCatalog catalog) {
        return catalog.contributors().stream()
                .<PersonDataContributor>map(this::of)
                .toList();
    }

    public PersonDataCatalog.Store of(PersonDataContributor store) {
        return new Step(store);
    }

    /** For a call that names no person, such as {@code externalDeliveries}. */
    public <T> T asStepOf(PersonScope person, Supplier<T> step) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.getObject().ofPerson(person.accountId(), person.identities());
            return step.get();
        }));
    }

    private final class Step implements PersonDataCatalog.Store {
        private final PersonDataContributor store;

        private Step(PersonDataContributor store) {
            this.store = store;
        }

        @Override
        public String store() {
            return store.store();
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return asStepOf(person, () -> rows.getObject().select(store, person));
        }

        @Override
        public PersonDataSelection left(PersonScope person) {
            return asStepOf(person, () -> rows.getObject().left(store, person));
        }

        @Override
        public void prepareErasure(PersonDataSelection selection, PersonScope person) {
            asStepOf(person, () -> {
                rows.getObject().prepare(store, selection, person);
                return true;
            });
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope person) {
            return asStepOf(person, () -> rows.getObject().export((PersonDataCatalog.Store) store, selection, person));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope person) {
            return asStepOf(person, () -> rows.getObject().erase(store, selection, person));
        }

        @Override
        public boolean reapplyOnRetry() {
            return store.reapplyOnRetry();
        }

        @Override
        public boolean selectionMustStayUnchanged() {
            return store.selectionMustStayUnchanged();
        }

        @Override
        public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
            return store.externalDeliveries(selection);
        }
    }
}
