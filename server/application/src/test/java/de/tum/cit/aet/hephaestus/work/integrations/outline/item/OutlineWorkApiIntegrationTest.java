package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

@WithOutline
class OutlineWorkApiIntegrationTest extends ToolWorkContract {
    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ItemIndexService index;

    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    protected List<Type> types() {
        return List.of(new Type("outline.document", "/work/outline/documents", false));
    }

    @Override
    protected Noun noun() {
        return new Noun("/work/outline/collections", "collection", "collectionId");
    }

    @Override
    protected Set<String> missing() {
        return Set.of(TYPES, "/work/outline/documents", "/work/outline/insights", "/work/outline/collections");
    }

    @Override
    protected Work prepare() {
        var reader = persistUser("testuser");
        var stranger = persistUser("mentor");
        var workspace = createWorkspace("outline-contract", "Contract", "outline-contract", AccountType.ORG, reader);
        ensureMembership(workspace, stranger, Membership.WorkspaceRole.MEMBER);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        var document = OutlineTestFixtures.document(documents, connection);
        document.setTitle("Recover a stalled export");
        document.setSlug("recover-a-stalled-export-x7HWxYz9");
        document = OutlineTestFixtures.listed(beans, connection, accountId(reader), document);
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, "https://wiki.example.com")
                .orElseThrow();
        link(
                accountId(stranger),
                provider,
                Objects.requireNonNull(connection.getProviderAccountId()),
                "outline-stranger");
        var item = index.importRoot(
                new ItemRegistration(workspace.getId(), DocumentEvents.DOCUMENT, document.getId(), null, null),
                connection.getId());
        return new Work(
                "outline-contract",
                accountId(reader),
                accountId(stranger),
                Map.of("outline.document", Long.toString(item.itemId())));
    }

    private void link(long account, IdentityProvider provider, String team, String subject) {
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(account));
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }
}
