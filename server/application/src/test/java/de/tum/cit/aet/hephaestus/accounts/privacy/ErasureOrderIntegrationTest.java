package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The order of a person's erasure, written down apart from the code that gives it. A step commits before the next one
 * starts, so a store that moves can lose the rows by which a later one finds the person.
 */
class ErasureOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountPurger purger;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldEraseTheStoresOfTheModulesInTheRecordedOrder() throws IOException {
        var dependents = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .collect(Collectors.toMap(PersonDataContributor::store, PersonDataContributor::dependentTables));
        assertThat(registry.stores())
                .extracting(store -> (store.owner().owner() + " " + store.store() + " "
                                + String.join(" ", dependents.get(store.store())))
                        .stripTrailing())
                .containsExactlyElementsOf(recorded("erasure-order.txt"));
        assertThat(registry.stores())
                .filteredOn(store -> store.owner().owner() == Owner.PLANS)
                .extracting(PersonDataRegistry.Store::store)
                .containsExactly("plan_program_person");
        // A copied identity authorizes reads of the review item until every store that uses it has finished.
        assertThat(registry.stores())
                .filteredOn(store -> store.owner().owner() == Owner.MENTORING)
                .extracting(PersonDataRegistry.Store::store)
                .endsWith("review_item_copied_identity");
    }

    /** The first statement on a table of each module, in the one transaction that ends the account. */
    @Test
    void shouldClearTheReferencesToAnAccountInTheRecordedOrder() throws IOException {
        long account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person")).getId());
        new TransactionTemplate(transactions).executeWithoutResult(status -> accounts.startErasureOnce(account));
        var tables = recorded("account-reference-order.txt");

        var sent = statements
                .measure(() -> new TransactionTemplate(transactions).execute(status -> {
                    purger.purgeInCurrentTransaction(account);
                    return account;
                }))
                .sql();

        assertThat(tables.stream()
                        .sorted(Comparator.comparingInt(table -> firstOn(table, sent)))
                        .toList())
                .containsExactlyElementsOf(tables);
    }

    private static int firstOn(String table, List<String> sent) {
        var named = Pattern.compile("\\b" + table + "\\b");
        return IntStream.range(0, sent.size())
                .filter(place -> named.matcher(sent.get(place)).find())
                .findFirst()
                .orElseThrow(() -> new AssertionError("No statement names " + table));
    }

    private static List<String> recorded(String file) throws IOException {
        return new ClassPathResource("person-data/" + file)
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .filter(line -> !line.startsWith("#"))
                .toList();
    }
}
