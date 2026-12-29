package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.adapter.CoreAccountPersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportBundleAssembler;
import de.tum.cit.aet.hephaestus.accounts.auth.webauthn.PasskeyErasureAdapter;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Done;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseReferences;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class AccountsDataOwner implements DataOwner {
    private final OwnedStores local;
    private final PasskeyErasureAdapter passkeys;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ExportBundleAssembler accounts;

    AccountsDataOwner(
            ObjectMapper mapper,
            CoreAccountPersonDataCatalog coreAccount,
            CorePrivacyPersonDataCatalog corePrivacy,
            ExportBundleAssembler accounts,
            PasskeyErasureAdapter passkeys,
            JdbcTemplate jdbc) {
        local = OwnedStores.of(coreAccount, corePrivacy);
        this.mapper = mapper;
        this.accounts = accounts;
        this.passkeys = passkeys;
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, Policy> stores() {
        return local.policies();
    }

    @Override
    public Found find(Search search) {
        return local.find(search);
    }

    @Override
    public Result erase(Removal removal) {
        if (!(removal instanceof EraseReferences account)) return local.erase(removal);
        passkeys.eraseAccount(account.accountId());
        var actor = new PersonScope(account.accountId(), List.of(), List.of());
        var steps = Objects.requireNonNull(local.stores().get(PersonDataStoreAdministrationContributor.STORE));
        steps.erase(steps.select(actor), actor);
        jdbc.update(
                "UPDATE person_data_request SET administrator_account_id=NULL,version=version+1 WHERE"
                        + " administrator_account_id=?",
                account.accountId());
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.ACCOUNTS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Frozen) request);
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
