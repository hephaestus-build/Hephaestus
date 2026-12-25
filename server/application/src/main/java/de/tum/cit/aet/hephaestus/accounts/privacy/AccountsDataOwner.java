package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.adapter.CoreAccountPersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportBundleAssembler;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class AccountsDataOwner extends OwnedStores implements DataOwner {
    private final ExportBundleAssembler accounts;

    AccountsDataOwner(
            ObjectMapper mapper,
            CoreAccountPersonDataCatalog coreAccount,
            CorePrivacyPersonDataCatalog corePrivacy,
            ExportBundleAssembler accounts) {
        super(mapper, coreAccount, corePrivacy);
        this.accounts = accounts;
    }

    @Override
    public Owner owner() {
        return Owner.ACCOUNTS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return records((Frozen) request);
        var data = accounts.assemble(current.accountId());
        return List.of(
                section("account", data.account()),
                section("identities", data.identities()),
                section("featureFlags", data.featureFlags()),
                section("preferences", data.preferences()),
                section("authEvents", data.authEvents()),
                section("aiChoice", data.aiChoice()),
                section("passkeys", data.passkeys()));
    }
}
