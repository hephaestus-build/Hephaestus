package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

@Import(InMemoryEvidenceObjects.class)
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
        return Set.of();
    }

    @Override
    protected boolean showsPeopleWhoChoseNoAi() {
        return false;
    }

    /** Outline names who wrote a page and not who wrote a passage, so the whole page is by the stranger. */
    @Override
    protected Said said() {
        var work = prepare();
        var item = Objects.requireNonNull(work.items().get("outline.document"));
        long workspace = workspaceId(work);
        var inWorkspace = OrganizationJobs.workspace(workspace);
        inWorkspace.run(() -> fixtureSql.write(jdbc -> jdbc.update(
                "UPDATE outline.document SET created_by_subject = ?, updated_by_subject = ? WHERE item_id = ?",
                "outline-stranger",
                "outline-stranger",
                Long.parseLong(item))));
        long connection = inWorkspace.call(() -> fixtureSql.read(jdbc -> Objects.requireNonNull(jdbc.queryForObject(
                "SELECT connection_id FROM outline.document WHERE item_id = ?", Long.class, Long.parseLong(item)))));
        return new Said(
                work, connection, Address.item("outline.document", item).parts(PartType.TEXT), "The document's words.");
    }

    @Override
    protected Whole whole() {
        var said = said();
        long item = Long.parseLong(said.part().item());
        OrganizationJobs.workspace(workspaceId(said.work()))
                .run(() -> fixtureSql.write(jdbc -> {
                    jdbc.update("""
                            INSERT INTO outline.comment(workspace_id, connection_id, document_id, comment_id, author_subject,
                                body, anchor_text, created_at, updated_at, reader_registration, reader_generation,
                                document_revision)
                            SELECT workspace_id, connection_id, id, 'first', 'outline-stranger', 'Say who runs the export.',
                                'words', now() - interval '1 hour', now() - interval '1 hour', reader_registration,
                                reader_generation, outline_revision
                            FROM outline.document WHERE item_id = ?
                            """, item);
                    jdbc.update("""
                            UPDATE outline.document SET comments_revision = outline_revision,
                                revisions_revision = outline_revision WHERE item_id = ?
                            """, item);
                }));
        return new Whole(
                said.work(),
                said.connection(),
                List.of(Address.item(said.part().kind(), said.part().item())));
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
        document.setBodyMarkdown(
                "[Export plan](/api/attachments.redirect?id=" + UUID.randomUUID() + ")\n\nThe document's words.");
        document = OutlineTestFixtures.listed(beans, connection, accountId(reader), document);
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, "https://wiki.example.com")
                .orElseThrow();
        link(
                accountId(stranger),
                provider,
                Objects.requireNonNull(connection.getProviderAccountId()),
                "outline-stranger");
        return new Work(
                "outline-contract",
                accountId(reader),
                accountId(stranger),
                Map.of("outline.document", Long.toString(Objects.requireNonNull(document.getItemId()))));
    }

    private void link(long account, IdentityProvider provider, String team, String subject) {
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(account));
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }
}
