package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The work of a tool with repositories or projects: GitHub and GitLab. */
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

    protected abstract IdentityProvider provider();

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
        long source = WorkspaceTestFixtures.sourceId(space);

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

    private ProviderUser person(IdentityProvider provider, long nativeId, String login) {
        var user = userRepository.save(TestUserFactory.createUser(nativeId, login, provider));
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, user);
        return user;
    }

    private String item(long workspace, long root, ItemKind kind, Place place, ProviderUser author, int number) {
        var opened = Instant.now().minus(3, ChronoUnit.DAYS);
        var work = StoredWorkFixtures.work(
                jdbc, place, kind.equals(ScmItemEvents.PULL_REQUEST), number, "Work " + number, null);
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
