package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The work of a tool with repositories or projects: GitHub and GitLab. */
@Import(InMemoryEvidenceObjects.class)
public abstract class RepositoryWorkContract extends ToolWorkContract {
    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private long source;
    private StoredWorkFixtures.@Nullable Work issue;

    @MockitoBean
    private ConnectionClients clients;

    protected abstract IdentityProvider provider();

    protected abstract Set<Requests.Read<?, ?>> operations();

    /** The tool answers with one comment on the issue. Its comments are read from the tool, not from the copy. */
    protected abstract void comment(
            Requests.Transport tool, StoredWorkFixtures.Work issue, long author, String words, Instant at);

    @Override
    protected Work prepare() {
        var provider = provider();
        var reader = person(provider, 420_001, "reader");
        var stranger = person(provider, 420_002, "stranger");
        var slug = tool() + "-contract";
        var workspace = createWorkspace(slug, "Contract", slug, AccountType.ORG, reader);
        ensureMembership(workspace, stranger, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(workspace, provider);
        long space = Objects.requireNonNull(workspace.getId());
        source = WorkspaceTestFixtures.sourceId(space);

        var place = StoredWorkFixtures.place(jdbc, provider, "acme/api", 420_003L, "PRIVATE");
        if (!place.gitHub()) fixtureRows.update("""
                    UPDATE gitlab.project SET issues_access = 'PRIVATE', merge_requests_access = 'PRIVATE',
                        repository_access = 'PRIVATE', feature_access_read_at = now() - interval '1 minute' WHERE id = ?
                    """, place.id());
        long connected = StoredWorkFixtures.connect(jdbc, space, source, place);
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(space, connected, place.nativeId(), place.serverId()),
                new ReaderListing.Listed(Set.of(reader.getNativeId())));
        long root = StoredWorkFixtures.selectPlace(space, source, place.id()).itemId();
        return new Work(
                slug,
                accountId(reader),
                accountId(stranger),
                Map.of(
                        types().getFirst().key(),
                        item(space, root, ScmItemEvents.PULL_REQUEST, place, reader, 1),
                        types().getLast().key(),
                        item(space, root, ScmItemEvents.ISSUE, place, reader, 2)));
    }

    @Override
    protected Said said() {
        var work = prepare();
        var type = types().getLast().key();
        var commented = Objects.requireNonNull(issue);
        long workspace = fixtureSql.read(rows -> Objects.requireNonNull(
                rows.queryForObject("SELECT id FROM workspace WHERE slug = ?", Long.class, work.workspace())));
        if (commented.place().gitHub()) StoredWorkFixtures.change(jdbc, commented, Map.of("node_id", "issue-node"));
        String words = "Please keep the old retry here.";
        Requests.Transport tool = mock();
        when(tool.principal())
                .thenReturn(new Requests.Principal(
                        workspace, source, commented.place().serverId(), kind().path(), "", "1"));
        comment(tool, commented, 420_002, words, Instant.now().minus(1, ChronoUnit.DAYS));
        var receiver = new Requests.Receiver(workspace, source);
        var client = new Requests.ConnectionClient(receiver, tool, operations());
        when(clients.open(receiver)).thenReturn(client);
        var item = Objects.requireNonNull(work.items().get(type));
        // The type of the lists is not always the kind of the item: a GitLab issue is a work item.
        var kind = commented.place().gitHub() ? ItemKind.GITHUB_ISSUE : ItemKind.GITLAB_WORK_ITEM;
        return new Said(work, source, Address.item(kind, item).parts(PartType.COMMENT), words);
    }

    private ProviderUser person(IdentityProvider provider, long nativeId, String login) {
        var user = userRepository.save(TestUserFactory.createUser(nativeId, login, provider));
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, user);
        return user;
    }

    private String item(long workspace, long root, ItemKind kind, Place place, ProviderUser author, int number) {
        var opened = Instant.now().minus(3, ChronoUnit.DAYS);
        var work = StoredWorkFixtures.work(
                jdbc, place, kind.equals(ScmItemEvents.PULL_REQUEST), number, "Work " + number, null);
        if (kind.equals(ScmItemEvents.ISSUE)) issue = work;
        StoredWorkFixtures.change(
                jdbc,
                work,
                Map.of(
                        "author_id",
                        author.getId(),
                        "created_at",
                        Timestamp.from(opened),
                        "updated_at",
                        Timestamp.from(opened.plus(1, ChronoUnit.DAYS))));
        return Long.toString(
                StoredWorkFixtures.selectWork(workspace, root, work.id()).itemId());
    }
}
