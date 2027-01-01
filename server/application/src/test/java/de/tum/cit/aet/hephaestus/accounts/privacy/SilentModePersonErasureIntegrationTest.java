package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.context.commands.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** The erasure of the admin who changed silent mode clears their name and their reason. The state stays. */
class SilentModePersonErasureIntegrationTest extends BaseIntegrationTest {
    private static final String STORE = "silent_mode";

    @Autowired
    private PersonDataService personData;

    @Autowired
    private SilentModeService silentMode;

    @Autowired
    private List<DataOwner> owners;

    @Autowired
    private AccountRepository accounts;

    @Test
    void shouldExportAndClearOnlyTheChangeOfTheSelectedAdmin() {
        long operator = admin("Erasing admin");
        long person = admin("Admin of silent mode");
        long next = admin("Next admin");
        silentMode.turnOn("My own words", person);
        UUID id = personData.preview(operator, person, List.of()).request().getId();
        personData.requestErasure(id, operator, true, false);
        assertThat(exported(id)).hasSize(1);
        var changed = silentMode.turnOn("Words of the next admin", next);

        assertThat(exported(id)).isEmpty();

        personData.run(id);

        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(silentMode.current()).isEqualTo(changed);
    }

    /** What the file for this request holds about silent mode now. */
    private JsonNode exported(UUID id) {
        var request = personData.get(id).request();
        var frozen = new DataOwner.Frozen(personData.scope(request), personData.selections(request));
        return owners.stream()
                .filter(owner -> owner.stores().containsKey(STORE))
                .flatMap(owner -> owner.export(frozen).stream())
                .filter(section -> section.name().equals(STORE))
                .findFirst()
                .orElseThrow()
                .value();
    }

    private long admin(String name) {
        var account = new Account(name);
        account.setOrganizationAdmin(true);
        return Objects.requireNonNull(accounts.saveAndFlush(account).getId());
    }
}
