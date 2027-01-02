package de.tum.cit.aet.hephaestus.organizations.membership;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.organizations.membership.onboarding.WorkspaceOnboardingLifecycle;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.WorkspacePersonDataCatalog;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.adapter.HostPairingPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class WorkspacesDataOwner implements DataOwner {
    private final OwnedStores local;
    private final WorkspaceLifecycleService personalSpace;
    private final WorkspaceOnboardingLifecycle onboarding;
    private final ObjectMapper mapper;
    private final AccountMembershipQuery memberships;

    WorkspacesDataOwner(
            PersonDataRows operations,
            ObjectMapper mapper,
            MembershipPersonDataCatalog roster,
            WorkspacePersonDataCatalog workspace,
            HostPairingPersonDataCatalog hostPairing,
            AccountMembershipQuery memberships,
            WorkspaceLifecycleService personalSpace,
            WorkspaceOnboardingLifecycle onboarding) {
        local = OwnedStores.of(operations, roster, workspace, hostPairing);
        this.mapper = mapper;
        this.memberships = memberships;
        this.personalSpace = personalSpace;
        this.onboarding = onboarding;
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
        // A personal space ends with its owner's account because nobody else can enter it.
        personalSpace.erasePersonalSpace(account.accountId());
        onboarding.eraseAccount(account.accountId());
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.WORKSPACES;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Frozen) request);
        var rows = memberships.membershipsForAccount(current.accountId()).stream()
                .map(m -> new Membership(
                        m.workspaceSlug(), m.workspaceName(), m.role().name()))
                .toList();
        return List.of(new Section(PortableField.WORKSPACE_MEMBERSHIPS, mapper.valueToTree(rows)));
    }

    private record Membership(String slug, String name, String role) {}
}
