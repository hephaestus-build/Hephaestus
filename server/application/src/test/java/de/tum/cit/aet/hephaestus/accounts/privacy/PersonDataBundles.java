package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The preview's records, read in one repeatable-read snapshot, for the store tests. No route returns them (ADR 0164).
 */
public final class PersonDataBundles {
    private PersonDataBundles() {}

    /** Store tests exercise the local projection, including the rows that must be withheld. */
    public static List<JsonNode> records(
            PersonDataContributor contributor, PersonDataSelection keys, PersonScope scope) {
        if (contributor instanceof PersonDataCatalog.Store store) return store.export(keys, scope);
        throw new AssertionError("Missing projection for " + contributor.store());
    }

    public static JsonNode of(
            ExportRunner exports, PersonDataService service, PlatformTransactionManager transactions, UUID request) {
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return Objects.requireNonNull(read.execute(status -> exports.render(service.previewRecords(request), null)));
    }
}
