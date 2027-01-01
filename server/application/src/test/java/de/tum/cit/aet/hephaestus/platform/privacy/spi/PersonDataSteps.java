package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataScopeResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Calls a store of personal data as a step of a person's request does: in a transaction that binds the person, and
 * through {@link PersonDataRows}, which admits the person's rows of every workspace.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PersonDataSteps {
    private final ObjectProvider<PersonDataRegistry> registry;
    private final ObjectProvider<PersonDataScopeResolver> scopes;
    private final ObjectProvider<PersonDataRows> rows;
    private final ObjectProvider<OwnerScope> owners;
    private final TransactionTemplate transactions;

    public PersonDataSteps(
            ObjectProvider<PersonDataRegistry> registry,
            ObjectProvider<PersonDataScopeResolver> scopes,
            ObjectProvider<PersonDataRows> rows,
            ObjectProvider<OwnerScope> owners,
            TransactionTemplate transactions,
            FixtureSql fixtureSql) {
        this.registry = registry;
        this.scopes = scopes;
        this.rows = rows;
        this.owners = owners;
        this.transactions = fixtureSql.asCaller(transactions);
    }

    /** A store test reads a fresh preview in the transaction that binds the verified person. */
    public DataOwner.Frozen preview(PersonDataService service, UUID request) {
        var row = service.findDelivery(request).orElseThrow();
        if (row.getState() != PersonDataRequest.State.PREVIEW
                || row.getExpiresAt().isBefore(Instant.now()))
            throw new AssertionError("This test needs an open preview");
        var person = service.scope(row);
        var selected = service.selections(row);
        var current = scopes.getObject().resolve(person.accountId(), person.identities());
        owners.getObject().ofPerson(person.accountId(), person.identities());
        if (!person.equals(current) || !registry.getObject().unchanged(person, selected))
            throw new AssertionError("The test changed the person or selected rows after preview");
        return new DataOwner.Frozen(person, selected);
    }

    public JsonNode previewFile(
            ExportRunner exports, PersonDataService service, PlatformTransactionManager manager, UUID id) {
        var read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return Objects.requireNonNull(read.execute(status -> exports.render(preview(service, id), null)));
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
