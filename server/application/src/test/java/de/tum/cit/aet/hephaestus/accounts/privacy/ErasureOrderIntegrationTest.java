package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.ClassUtils;

/**
 * The order of a person's erasure, written down apart from the code that gives it. A step commits before the next one
 * starts, so a store that moves can lose the rows by which a later one finds the person.
 */
class ErasureOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private List<DataOwner> owners;

    @Autowired
    private List<AccountErasureContributor> accountReferences;

    @Test
    void shouldEraseTheStoresOfTheModulesInTheRecordedOrder() throws IOException {
        var ownerOf = new HashMap<String, DataOwner.Owner>();
        for (var owner : owners) for (var store : owner.stores()) ownerOf.put(store, owner.owner());

        assertThat(registry.stores())
                .extracting(store -> ownerOf.get(store.store()) + " " + store.store())
                .containsExactlyElementsOf(recorded("erasure-order.txt"));
    }

    @Test
    void shouldClearTheReferencesToAnAccountInTheRecordedOrder() throws IOException {
        assertThat(accountReferences)
                .extracting(module -> ClassUtils.getUserClass(module).getSimpleName())
                .containsExactlyElementsOf(recorded("account-reference-order.txt"));
    }

    private static List<String> recorded(String file) throws IOException {
        return new ClassPathResource("person-data/" + file)
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .filter(line -> !line.startsWith("#"))
                .toList();
    }
}
