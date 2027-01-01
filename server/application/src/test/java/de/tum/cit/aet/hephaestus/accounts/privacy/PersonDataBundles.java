package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The preview's records, read in one repeatable-read snapshot, for the store tests. No route returns them.
 */
public final class PersonDataBundles {
    /** A store has no caller here, so this class takes the place of the service, which spans the workspaces. */
    private static final String REASON = "a store test reads or erases the rows of one person in every workspace";

    private PersonDataBundles() {}

    /** Store tests exercise the local projection, including the rows that must be withheld. */
    public static List<JsonNode> records(
            PersonDataContributor contributor, PersonDataSelection keys, PersonScope scope) {
        if (!(contributor instanceof PersonDataCatalog.Store store)) {
            throw new AssertionError("Missing projection for " + contributor.store());
        }
        try (var _ = TenancyBypass.open(REASON)) {
            return store.export(keys, scope);
        }
    }

    public static PersonDataSelection select(PersonDataContributor contributor, PersonScope scope) {
        try (var _ = TenancyBypass.open(REASON)) {
            return contributor.select(scope);
        }
    }

    /** The store reads in the transaction of its service. The rows have no organization outside one. */
    public static List<JsonNode> records(
            TransactionOperations transactions,
            PersonDataContributor contributor,
            PersonDataSelection keys,
            PersonScope scope) {
        return Objects.requireNonNull(transactions.execute(status -> records(contributor, keys, scope)));
    }

    public static PersonDataSelection select(
            TransactionOperations transactions, PersonDataContributor contributor, PersonScope scope) {
        return Objects.requireNonNull(transactions.execute(status -> select(contributor, scope)));
    }

    public static long erase(PersonDataContributor contributor, PersonDataSelection keys, PersonScope scope) {
        try (var _ = TenancyBypass.open(REASON)) {
            return contributor.erase(keys, scope);
        }
    }

    public static JsonNode of(
            ExportRunner exports, PersonDataService service, PlatformTransactionManager transactions, UUID request) {
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return Objects.requireNonNull(read.execute(status -> exports.render(service.previewRecords(request), null)));
    }
}
