package de.tum.cit.aet.hephaestus.work.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The work of GitHub and GitLab as long as both are in the same tables. */
public abstract class RepositoryWorkContract extends ToolWorkContract {
    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositorySyncTargets syncTargets;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ItemIndexService index;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private JdbcTemplate jdbc;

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

        var repository = new Repository();
        repository.setNativeId(420_003L);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("api");
        repository.setNameWithOwner("acme/api");
        repository.setHtmlUrl(provider.getServerUrl() + "/acme/api");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setPrivate(true);
        repository.setDefaultBranch("main");
        repository = repositories.saveAndFlush(repository);
        jdbc.update("""
                UPDATE repository SET issues_access='PRIVATE',merge_requests_access='PRIVATE',
                    repository_access='PRIVATE',feature_access_read_at=now() - interval '1 minute' WHERE id=?
                """, repository.getId());
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "acme/api", 420_003L));
        var monitor = monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(space, source, 420_003L)
                .orElseThrow();
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(
                        space, monitor.getId(), 420_003L, Objects.requireNonNull(provider.getId())),
                new ReaderListing.Listed(Set.of(reader.getNativeId())));
        long root = index.importRoot(
                        new ItemRegistration(
                                space,
                                ScmItemEvents.REPOSITORY,
                                Objects.requireNonNull(repository.getId()),
                                null,
                                null),
                        source)
                .itemId();
        return new Work(
                slug,
                accountId(reader),
                accountId(stranger),
                Map.of(
                        types().getFirst().key(),
                        item(space, root, ScmItemEvents.PULL_REQUEST, new PullRequest(), repository, reader, 1),
                        types().getLast().key(),
                        item(space, root, ScmItemEvents.ISSUE, new Issue(), repository, reader, 2)));
    }

    private User person(IdentityProvider provider, long nativeId, String login) {
        var user = userRepository.save(TestUserFactory.createUser(nativeId, login, provider));
        TestUserFactory.ensureAccountForUser(accountRepository, identities, user);
        return user;
    }

    private String item(
            long workspace, long root, ItemKind kind, Issue work, Repository repository, User author, int number) {
        var opened = Instant.now().minus(3, ChronoUnit.DAYS);
        work.setNativeId(420_010L + number);
        work.setProviderId(repository.getProviderId());
        work.setRepository(repository);
        work.setAuthor(author);
        work.setNumber(number);
        work.setTitle("Work " + number);
        work.setState(Issue.State.OPEN);
        work.setCreatedAt(opened);
        work.setUpdatedAt(opened.plus(1, ChronoUnit.DAYS));
        var stored = issues.saveAndFlush(work);
        return Long.toString(index.upsert(new ItemRegistration(workspace, kind, stored.getId(), root, null))
                .itemId());
    }
}
