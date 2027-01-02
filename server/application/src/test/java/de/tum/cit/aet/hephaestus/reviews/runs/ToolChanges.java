package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.hibernate.Hibernate;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The changes of both tools in the tables of their own tool, for a test that says the same of each. */
final class ToolChanges {
    private final ApplicationContext beans;

    ToolChanges(ApplicationContext beans) {
        this.beans = beans;
    }

    /** A pull request of GitHub or a merge request of GitLab. */
    sealed interface Change {
        long getId();

        long getNativeId();

        long getServerId();

        long repositoryId();

        int getNumber();

        @Nullable
        String getTitle();

        void setTitle(String title);

        @Nullable
        String getBody();

        void setBody(@Nullable String body);

        void setDraft(boolean draft);

        @Nullable
        ProviderUser getAuthor();

        Set<ProviderUser> getAssignees();

        @Nullable
        String getHtmlUrl();

        @Nullable
        String getHeadRefOid();

        void setHeadRefOid(@Nullable String commit);

        @Nullable
        String getBaseRefOid();

        void setBaseRefOid(@Nullable String commit);

        @Nullable
        String getBaseRefName();

        @Nullable
        Instant getReviewersObservedAt();

        @Nullable
        Instant getCreatedAt();

        void setCreatedAt(@Nullable Instant at);

        @Nullable
        Instant getUpdatedAt();

        void setUpdatedAt(@Nullable Instant at);

        void setClosedAt(@Nullable Instant at);

        void setMergedAt(@Nullable Instant at);

        void merge(ProviderUser merger, Instant at);

        ScmEventPayload.PullRequestData data();
    }

    Optional<Change> findById(long id) {
        return inTransaction(() -> beans.getBean(MergeRequestRepository.class)
                .findById(id)
                .map(ToolChanges::loaded)
                .or(() ->
                        beans.getBean(PullRequestRepository.class).findById(id).map(ToolChanges::loaded)));
    }

    private <T> T inTransaction(Supplier<T> read) {
        return Objects.requireNonNull(
                new TransactionTemplate(beans.getBean(PlatformTransactionManager.class)).execute(status -> read.get()));
    }

    /** With the repository and the people that {@link Change#data} names, which a test asks for later. */
    private static Change loaded(MergeRequest row) {
        Hibernate.initialize(row.getProject());
        Hibernate.initialize(row.getAuthor());
        Hibernate.initialize(row.getMergeUser());
        return new OfGitLab(row);
    }

    private static Change loaded(PullRequest row) {
        Hibernate.initialize(row.getRepository());
        Hibernate.initialize(row.getAuthor());
        Hibernate.initialize(row.getMergedBy());
        return new OfGitHub(row);
    }

    Change saveAndFlush(Change change) {
        return inTransaction(() -> switch (change) {
            case OfGitLab gitLab ->
                loaded(beans.getBean(MergeRequestRepository.class).saveAndFlush(gitLab.row()));
            case OfGitHub gitHub ->
                loaded(beans.getBean(PullRequestRepository.class).saveAndFlush(gitHub.row()));
        });
    }

    /** The row itself, which only GitHub has. */
    PullRequest pullRequest(long id) {
        return beans.getBean(PullRequestRepository.class).findById(id).orElseThrow();
    }

    HeadCheckRuns headCheckRuns(long id) {
        return beans.getBean(PullRequestRepository.class).findHeadCheckRuns(id).orElseThrow();
    }

    StoredRepository repository(long id) {
        return beans.getBean(StoredWorkReader.class).repository(id).orElseThrow();
    }

    private StoredReview review(long changeId, long id) {
        return beans.getBean(StoredWorkReader.class).reviewsOf(changeId).stream()
                .filter(review -> Long.valueOf(id).equals(review.id()))
                .findFirst()
                .orElseThrow();
    }

    /** A public repository that the connection reads. */
    StoredRepository connected(
            IdentityProviderType type, long workspaceId, long connectionId, long serverId, String path, String url) {
        long id;
        if (type == IdentityProviderType.GITLAB) {
            var project = new Project();
            project.setNativeId(nativeId());
            project.setServerId(serverId);
            project.setName("source");
            project.setPathWithNamespace(path);
            project.setWebUrl(url);
            project.setDefaultBranch("main");
            project.setVisibility(ProjectVisibility.PUBLIC);
            id = beans.getBean(ProjectRepository.class).saveAndFlush(project).getId();
        } else {
            var repository = new Repository();
            repository.setNativeId(nativeId());
            repository.setServerId(serverId);
            repository.setName("source");
            repository.setNameWithOwner(path);
            repository.setHtmlUrl(url);
            repository.setDefaultBranch("main");
            repository.setVisibility(Repository.Visibility.PUBLIC);
            repository.setCreatedAt(Instant.now());
            repository.setUpdatedAt(Instant.now());
            id = beans.getBean(RepositoryRepository.class)
                    .saveAndFlush(repository)
                    .getId();
        }
        var stored = repository(id);
        connect(type, workspaceId, connectionId, stored, path);
        return stored;
    }

    void connect(
            IdentityProviderType type, long workspaceId, long connectionId, StoredRepository repository, String path) {
        if (type == IdentityProviderType.GITLAB) {
            var row = new ConnectedProject();
            row.setWorkspaceId(workspaceId);
            row.setConnectionId(connectionId);
            row.setServerId(repository.serverId());
            row.setPathWithNamespace(path);
            row.setNativeId(repository.nativeId());
            beans.getBean(ConnectedProjectRepository.class).saveAndFlush(row);
        } else {
            var row = new ConnectedRepository();
            row.setWorkspaceId(workspaceId);
            row.setConnectionId(connectionId);
            row.setServerId(repository.serverId());
            row.setNameWithOwner(path);
            row.setNativeId(repository.nativeId());
            beans.getBean(ConnectedRepositoryRepository.class).saveAndFlush(row);
        }
    }

    /** An open change that is not stored yet. */
    Change open(IdentityProviderType type, StoredRepository repository, int number, ProviderUser author) {
        if (type == IdentityProviderType.GITLAB) {
            var row = new MergeRequest();
            row.setNativeId(nativeId());
            row.setServerId(repository.serverId());
            row.setProject(beans.getBean(ProjectRepository.class)
                    .findById(repository.id())
                    .orElseThrow());
            row.setIid(number);
            row.setTitle("A bounded change");
            row.setDescription("Describe this change");
            row.setState(MergeRequest.State.OPENED);
            row.setAuthor(author);
            row.setWebUrl(repository.url() + "/-/merge_requests/" + number);
            row.setCreatedAt(Instant.now());
            row.setUpdatedAt(Instant.now());
            row.setTargetBranch("main");
            row.setSourceBranch("topic-" + number);
            row.setBaseSha("a".repeat(40));
            row.setHeadSha("b".repeat(40));
            row.setCommits(1);
            return new OfGitLab(row);
        }
        var row = new PullRequest();
        row.setNativeId(nativeId());
        row.setServerId(repository.serverId());
        row.setRepository(beans.getBean(RepositoryRepository.class)
                .findById(repository.id())
                .orElseThrow());
        row.setNumber(number);
        row.setTitle("A bounded change");
        row.setBody("Describe this change");
        row.setState(Issue.State.OPEN);
        row.setAuthor(author);
        row.setHtmlUrl(repository.url() + "/pull/" + number);
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        row.setBaseRefName("main");
        row.setHeadRefName("topic-" + number);
        row.setBaseRefOid("a".repeat(40));
        row.setHeadRefOid("b".repeat(40));
        row.setCommits(1);
        return new OfGitHub(row);
    }

    StoredReview comment(long changeId, ProviderUser reviewer, String body) {
        if (!(findById(changeId).orElseThrow() instanceof OfGitHub(PullRequest change)))
            throw new IllegalArgumentException("Only GitHub sends an event for a review");
        var review = submitted(change, reviewer, PullRequestReview.State.COMMENTED, Instant.now());
        review.setBody(body);
        review.setCommitId(change.getHeadRefOid());
        return review(
                changeId,
                beans.getBean(PullRequestReviewRepository.class)
                        .saveAndFlush(review)
                        .getId());
    }

    record ApprovalRef(long id, long nativeId) {}

    /** GitLab has one approval of a person, so a second one replaces the first. It names no commit. */
    ApprovalRef approve(long changeId, ProviderUser approver, Instant at, String commit) {
        return switch (findById(changeId).orElseThrow()) {
            case OfGitLab(MergeRequest change) -> {
                var approval = approvals().findByMergeRequest_Id(changeId).stream()
                        .filter(given -> given.getUser().getId().equals(approver.getId()))
                        .findFirst()
                        .orElseGet(Approval::new);
                approval.setMergeRequest(change);
                approval.setUser(approver);
                approval.setApprovedAt(at);
                approval.setWithdrawnAt(null);
                long id = approvals().saveAndFlush(approval).getId();
                yield new ApprovalRef(id, id);
            }
            case OfGitHub(PullRequest change) -> {
                var review = submitted(change, approver, PullRequestReview.State.APPROVED, at);
                review.setCommitId(commit);
                var saved = beans.getBean(PullRequestReviewRepository.class).saveAndFlush(review);
                yield new ApprovalRef(saved.getId(), saved.getNativeId());
            }
        };
    }

    void withdraw(long approvalId, Instant at) {
        var gitLab = approvals().findById(approvalId);
        if (gitLab.isPresent()) {
            gitLab.get().setWithdrawnAt(at);
            approvals().saveAndFlush(gitLab.get());
            return;
        }
        var review = pullRequestReview(approvalId);
        review.setDismissed(true);
        beans.getBean(PullRequestReviewRepository.class).saveAndFlush(review);
    }

    PullRequestReview pullRequestReview(long id) {
        return beans.getBean(PullRequestReviewRepository.class).findById(id).orElseThrow();
    }

    ScmEventPayload.ReviewData data(StoredReview review) {
        return inTransaction(() -> GitHubPayloads.reviewData(pullRequestReview(Objects.requireNonNull(review.id())))
                .orElseThrow());
    }

    private ApprovalRepository approvals() {
        return beans.getBean(ApprovalRepository.class);
    }

    private static PullRequestReview submitted(
            PullRequest change, ProviderUser reviewer, PullRequestReview.State state, Instant at) {
        var review = new PullRequestReview();
        review.setServerId(change.getServerId());
        review.setNativeId(nativeId());
        review.setPullRequest(change);
        review.setAuthor(reviewer);
        review.setState(state);
        review.setSubmittedAt(at);
        review.setHtmlUrl(change.getHtmlUrl() + "#review-" + review.getNativeId());
        return review;
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }

    private record OfGitLab(MergeRequest row) implements Change {
        @Override
        public long getId() {
            return row.getId();
        }

        @Override
        public long getNativeId() {
            return row.getNativeId();
        }

        @Override
        public long getServerId() {
            return row.getServerId();
        }

        @Override
        public long repositoryId() {
            return row.getProject().getId();
        }

        @Override
        public int getNumber() {
            return row.getIid();
        }

        @Override
        public @Nullable String getTitle() {
            return row.getTitle();
        }

        @Override
        public void setTitle(String title) {
            row.setTitle(title);
        }

        @Override
        public @Nullable String getBody() {
            return row.getDescription();
        }

        @Override
        public void setBody(@Nullable String body) {
            row.setDescription(body);
        }

        @Override
        public void setDraft(boolean draft) {
            row.setDraft(draft);
        }

        @Override
        public @Nullable ProviderUser getAuthor() {
            return row.getAuthor();
        }

        @Override
        public Set<ProviderUser> getAssignees() {
            return row.getAssignees();
        }

        @Override
        public @Nullable String getHtmlUrl() {
            return row.getWebUrl();
        }

        @Override
        public @Nullable String getHeadRefOid() {
            return row.getHeadSha();
        }

        @Override
        public void setHeadRefOid(@Nullable String commit) {
            row.setHeadSha(commit);
        }

        @Override
        public @Nullable String getBaseRefOid() {
            return row.getBaseSha();
        }

        @Override
        public void setBaseRefOid(@Nullable String commit) {
            row.setBaseSha(commit);
        }

        @Override
        public @Nullable String getBaseRefName() {
            return row.getTargetBranch();
        }

        @Override
        public @Nullable Instant getReviewersObservedAt() {
            return row.getReviewersObservedAt();
        }

        @Override
        public @Nullable Instant getCreatedAt() {
            return row.getCreatedAt();
        }

        @Override
        public void setCreatedAt(@Nullable Instant at) {
            row.setCreatedAt(at);
        }

        @Override
        public @Nullable Instant getUpdatedAt() {
            return row.getUpdatedAt();
        }

        @Override
        public void setUpdatedAt(@Nullable Instant at) {
            row.setUpdatedAt(at);
        }

        @Override
        public void setClosedAt(@Nullable Instant at) {
            row.setClosedAt(at);
        }

        @Override
        public void setMergedAt(@Nullable Instant at) {
            row.setMergedAt(at);
        }

        @Override
        public void merge(ProviderUser merger, Instant at) {
            row.setState(MergeRequest.State.MERGED);
            row.setMergedAt(at);
            row.setMergeUser(merger);
        }

        @Override
        public ScmEventPayload.PullRequestData data() {
            return GitLabPayloads.pullRequest(row);
        }
    }

    private record OfGitHub(PullRequest row) implements Change {
        @Override
        public long getId() {
            return row.getId();
        }

        @Override
        public long getNativeId() {
            return Objects.requireNonNull(row.getNativeId());
        }

        @Override
        public long getServerId() {
            return row.getServerId();
        }

        @Override
        public long repositoryId() {
            return row.getRepository().getId();
        }

        @Override
        public int getNumber() {
            return row.getNumber();
        }

        @Override
        public @Nullable String getTitle() {
            return row.getTitle();
        }

        @Override
        public void setTitle(String title) {
            row.setTitle(title);
        }

        @Override
        public @Nullable String getBody() {
            return row.getBody();
        }

        @Override
        public void setBody(@Nullable String body) {
            row.setBody(body);
        }

        @Override
        public void setDraft(boolean draft) {
            row.setDraft(draft);
        }

        @Override
        public @Nullable ProviderUser getAuthor() {
            return row.getAuthor();
        }

        @Override
        public Set<ProviderUser> getAssignees() {
            return row.getAssignees();
        }

        @Override
        public @Nullable String getHtmlUrl() {
            return row.getHtmlUrl();
        }

        @Override
        public @Nullable String getHeadRefOid() {
            return row.getHeadRefOid();
        }

        @Override
        public void setHeadRefOid(@Nullable String commit) {
            row.setHeadRefOid(commit);
        }

        @Override
        public @Nullable String getBaseRefOid() {
            return row.getBaseRefOid();
        }

        @Override
        public void setBaseRefOid(@Nullable String commit) {
            row.setBaseRefOid(commit);
        }

        @Override
        public @Nullable String getBaseRefName() {
            return row.getBaseRefName();
        }

        @Override
        public @Nullable Instant getReviewersObservedAt() {
            return row.getReviewersObservedAt();
        }

        @Override
        public @Nullable Instant getCreatedAt() {
            return row.getCreatedAt();
        }

        @Override
        public void setCreatedAt(@Nullable Instant at) {
            row.setCreatedAt(at);
        }

        @Override
        public @Nullable Instant getUpdatedAt() {
            return row.getUpdatedAt();
        }

        @Override
        public void setUpdatedAt(@Nullable Instant at) {
            row.setUpdatedAt(at);
        }

        @Override
        public void setClosedAt(@Nullable Instant at) {
            row.setClosedAt(at);
        }

        @Override
        public void setMergedAt(@Nullable Instant at) {
            row.setMergedAt(at);
        }

        @Override
        public void merge(ProviderUser merger, Instant at) {
            row.setState(Issue.State.MERGED);
            row.setMerged(true);
            row.setMergedAt(at);
            row.setClosedAt(at);
            row.setMergedBy(merger);
        }

        @Override
        public ScmEventPayload.PullRequestData data() {
            return GitHubPayloads.pullRequestData(row);
        }
    }
}
