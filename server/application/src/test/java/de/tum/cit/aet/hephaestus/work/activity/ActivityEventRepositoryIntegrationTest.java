package de.tum.cit.aet.hephaestus.work.activity;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/**
 * Integration tests for {@link ActivityEventService#backfillCommitActors(Long)}.
 *
 * Native admission guards ledger maintenance after a stable commit author reference is available.
 */
@Transactional
class ActivityEventRepositoryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ActivityEventRepository activityEventRepository;

    @Autowired
    private ActivityEventService activityEventService;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private CommitRepository commitRepository;

    private Workspace workspace;
    private IdentityProvider gitProvider;
    private User author;
    private Repository targetRepository;
    private Repository otherRepository;

    @BeforeEach
    void setUp() {
        workspace = new Workspace();
        workspace.setWorkspaceSlug(Unique.name("backfill-workspace"));
        workspace.setDisplayName("Backfill Workspace");
        workspace.setAccountLogin(Unique.name("backfill-org"));
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);

        gitProvider = IdentityProviderFixtures.provider(
                gitProviderRepository, IdentityProviderType.GITLAB, "https://gitlab.com");

        author = new User();
        author.setNativeId(Unique.id());
        author.setLogin(Unique.name("alice"));
        author.setName("Alice");
        author.setAvatarUrl("https://example.com/alice.png");
        author.setHtmlUrl("https://gitlab.com/alice");
        author.setType(User.Type.USER);
        author.setCreatedAt(Instant.now());
        author.setUpdatedAt(Instant.now());
        author.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        author = userRepository.save(author);

        targetRepository = persistRepository(workspace.getAccountLogin() + "/target");
        otherRepository = persistRepository(workspace.getAccountLogin() + "/sibling");
    }

    private Repository persistRepository(String nameWithOwner) {
        Repository repo = new Repository();
        repo.setNativeId(Unique.id());
        repo.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repo.setNameWithOwner(nameWithOwner);
        repo.setHtmlUrl("https://gitlab.com/" + nameWithOwner);
        repo.setVisibility(Repository.Visibility.PRIVATE);
        repo.setDefaultBranch("main");
        repo.setPushedAt(Instant.now());
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        return repositoryRepository.save(repo);
    }

    private Commit persistCommit(String sha, Repository repo, @Nullable User commitAuthor) {
        Commit commit = new Commit();
        commit.setSha(sha);
        commit.setMessage("initial commit");
        commit.setAuthoredAt(Instant.parse("2024-06-01T10:00:00Z"));
        commit.setCommittedAt(Instant.parse("2024-06-01T10:00:00Z"));
        commit.setRepository(repo);
        commit.setAuthor(commitAuthor);
        commit.setAuthorEmail("alice@example.com");
        return commitRepository.save(commit);
    }

    private ActivityEvent persistCommitCreatedEvent(Commit commit, @Nullable User actor) {
        Instant occurredAt = commit.getAuthoredAt();
        ActivityEvent event = ActivityEvent.builder()
                .id(UUID.randomUUID())
                .eventKey(ActivityEventType.COMMIT_CREATED.getValue() + ":"
                        + commit.getId()
                        + ":"
                        + occurredAt.toEpochMilli()
                        + ":"
                        + UUID.randomUUID())
                .eventType(ActivityEventType.COMMIT_CREATED)
                .occurredAt(occurredAt)
                .actorId(actor != null ? actor.getId() : null)
                .workspaceId(workspace.getId())
                .repositoryId(commit.getRepository().getId())
                .targetType(ActivityTargetType.COMMIT.getValue())
                .targetId(commit.getId())
                .ingestedAt(Instant.now())
                .build();
        return activityEventRepository.save(event);
    }

    @Test
    void backfillsOrphanCommitEvents() {
        Commit commit = persistCommit("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", targetRepository, null);
        ActivityEvent persisted = persistCommitCreatedEvent(commit, null);

        // Simulate the post-enrichment state: author_id resolved on git_commit.
        commit.setAuthor(author);
        commitRepository.save(commit);

        int updated = activityEventService.backfillCommitActors(targetRepository.getId());

        assertThat(updated).isEqualTo(1);
        ActivityEvent refreshed =
                activityEventRepository.findById(persisted.getId()).orElseThrow();
        assertThat(refreshed.getActorId()).isEqualTo(author.getId());
    }

    @Test
    @DisplayName("does not touch events whose git_commit still has a null author_id")
    void skipsCommitsWithUnresolvedAuthor() {
        Commit commit = persistCommit("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", targetRepository, null);
        persistCommitCreatedEvent(commit, null);

        int updated = activityEventService.backfillCommitActors(targetRepository.getId());

        assertThat(updated).isZero();
    }

    @Test
    void skipsEventsAlreadyHavingActor() {
        Commit commit = persistCommit("cccccccccccccccccccccccccccccccccccccccc", targetRepository, author);
        ActivityEvent persisted = persistCommitCreatedEvent(commit, author);

        int updated = activityEventService.backfillCommitActors(targetRepository.getId());

        assertThat(updated).isZero();
        ActivityEvent refreshed =
                activityEventRepository.findById(persisted.getId()).orElseThrow();
        assertThat(refreshed.getActorId()).isEqualTo(author.getId());
    }

    @Test
    void scopesBackfillToRequestedRepository() {
        Commit targetCommit = persistCommit("dddddddddddddddddddddddddddddddddddddddd", targetRepository, null);
        Commit otherCommit = persistCommit("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", otherRepository, null);
        ActivityEvent targetEvent = persistCommitCreatedEvent(targetCommit, null);
        ActivityEvent otherEvent = persistCommitCreatedEvent(otherCommit, null);

        targetCommit.setAuthor(author);
        otherCommit.setAuthor(author);
        commitRepository.save(targetCommit);
        commitRepository.save(otherCommit);

        int updated = activityEventService.backfillCommitActors(targetRepository.getId());

        assertThat(updated).isEqualTo(1);
        ActivityEvent refreshedTarget =
                activityEventRepository.findById(targetEvent.getId()).orElseThrow();
        ActivityEvent refreshedOther =
                activityEventRepository.findById(otherEvent.getId()).orElseThrow();
        assertThat(refreshedTarget.getActorId()).isEqualTo(author.getId());
        assertThat(refreshedOther.getActorId()).isNull();
    }

    @Test
    void skipsAnErasedNativeAuthorWithoutSkippingAnotherAuthorInTheSameBatch() {
        var other = userRepository.saveAndFlush(
                TestUserFactory.createUser(Unique.id(), Unique.name("another-person"), gitProvider));
        var targetCommit = persistCommit("ffffffffffffffffffffffffffffffffffffffff", targetRepository, author);
        var otherCommit = persistCommit("1111111111111111111111111111111111111111", targetRepository, other);
        var targetEvent = persistCommitCreatedEvent(targetCommit, null);
        var otherEvent = persistCommitCreatedEvent(otherCommit, null);
        activityEventRepository.flush();
        databaseTestUtils.erase(
                Objects.requireNonNull(gitProvider.getId()),
                author.getNativeId().toString(),
                "");
        assertThat(activityEventService.backfillCommitActors(targetRepository.getId()))
                .isEqualTo(1);
        assertThat(activityEventRepository
                        .findById(targetEvent.getId())
                        .orElseThrow()
                        .getActorId())
                .isNull();
        assertThat(activityEventRepository
                        .findById(otherEvent.getId())
                        .orElseThrow()
                        .getActorId())
                .isEqualTo(other.getId());
        assertThat(activityEventService.backfillCommitActors(targetRepository.getId()))
                .isZero();
    }

    @Test
    void ignoresNonCommitEvents() {
        Instant occurredAt = Instant.parse("2024-06-01T10:00:00Z");
        ActivityEvent prEvent = ActivityEvent.builder()
                .id(UUID.randomUUID())
                .eventKey(ActivityEventType.PULL_REQUEST_OPENED.getValue() + ":42:" + occurredAt.toEpochMilli())
                .eventType(ActivityEventType.PULL_REQUEST_OPENED)
                .occurredAt(occurredAt)
                .actorId(null)
                .workspaceId(workspace.getId())
                .repositoryId(targetRepository.getId())
                .targetType(ActivityTargetType.PULL_REQUEST.getValue())
                .targetId(42L)
                .ingestedAt(Instant.now())
                .build();
        activityEventRepository.save(prEvent);

        int updated = activityEventService.backfillCommitActors(targetRepository.getId());

        assertThat(updated).isZero();
        ActivityEvent refreshed =
                activityEventRepository.findById(prEvent.getId()).orElseThrow();
        assertThat(refreshed.getActorId()).isNull();
    }
}
