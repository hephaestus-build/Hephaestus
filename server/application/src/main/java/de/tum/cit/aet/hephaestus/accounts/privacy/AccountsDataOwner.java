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
    private final ObjectMapper mapper;
    private final ExportBundleAssembler accounts;

    AccountsDataOwner(
            ObjectMapper mapper,
            CoreAccountPersonDataCatalog coreAccount,
            CorePrivacyPersonDataCatalog corePrivacy,
            ExportBundleAssembler accounts) {
        super(coreAccount, corePrivacy);
        this.mapper = mapper;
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
                new Section(PortableField.ACCOUNT, mapper.valueToTree(data.account())),
                new Section(PortableField.IDENTITIES, mapper.valueToTree(data.identities())),
                new Section(PortableField.FEATURE_FLAGS, mapper.valueToTree(data.featureFlags())),
                new Section(PortableField.PREFERENCES, mapper.valueToTree(data.preferences())),
                new Section(PortableField.AUTH_EVENTS, mapper.valueToTree(data.authEvents())),
                new Section(PortableField.AI_CHOICE, mapper.valueToTree(data.aiChoice())),
                new Section(PortableField.PASSKEYS, mapper.valueToTree(data.passkeys())));
    }
}
