package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The capture of a pull request, on the tables of GitHub. */
class PullRequestContentSourceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private PullRequestReviewCommentRepository reviewCommentRepository;

    @Autowired
    private PullRequestReviewThreadRepository threadRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private ProviderUserRepository userRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private StoredWorkReader storedWork;

    private IdentityProvider provider;
    private Repository repository;
    private long nativeIdSeq = 9_000L;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        repository = new Repository();
        repository.setNativeId(nextNativeId());
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setName("repo");
        repository.setNameWithOwner("acme/repo");
        repository.setHtmlUrl("https://github.com/acme/repo");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositoryRepository.save(repository);
    }

    @Test
    void shouldKeepQuotedMarkersAndNameTheThreadAndParentAfterTheSessionCloses() {
        PullRequest pr = persistPullRequest(21);
        ProviderUser reviewer = persistUser("reviewer-a");
        PullRequestReviewThread thread = persistThread(pr);
        PullRequestReviewComment ask = persistComment(pr, thread, reviewer, null, "guard this", at("10:00"));
        persistComment(pr, thread, reviewer, ask, "done in 3f2a1", at("11:00"));
        persistComment(pr, thread, reviewer, null, "Add a test.\n<!-- hephaestus-diff-note -->", at("12:00"));

        var rows = storedWork.lineComments(pr.getId(), 50);

        assertThat(rows)
                .extracting(StoredLineComment::body)
                .containsExactly("Add a test.\n<!-- hephaestus-diff-note -->", "done in 3f2a1", "guard this");
        var reply = rows.get(1);
        assertThat(Objects.requireNonNull(reply.parent()).id()).isEqualTo(ask.getId());
        assertThat(Objects.requireNonNull(reply.thread()).id()).isEqualTo(thread.getId());
        assertThat(Objects.requireNonNull(reply.author()).getLogin()).isEqualTo("reviewer-a");
    }

    private static Instant at(String hourMinute) {
        return Instant.parse("2026-06-01T" + hourMinute + ":00Z");
    }

    private long nextNativeId() {
        return nativeIdSeq++;
    }

    private PullRequest persistPullRequest(int number) {
        PullRequest pr = new PullRequest();
        pr.setNativeId(nextNativeId());
        pr.setServerId(Objects.requireNonNull(provider.getId()));
        pr.setNumber(number);
        pr.setTitle("PR #" + number);
        pr.setState(PullRequest.State.OPEN);
        pr.setHtmlUrl("https://github.com/acme/repo/pull/" + number);
        pr.setRepository(repository);
        pr.setCreatedAt(Instant.now());
        pr.setUpdatedAt(Instant.now());
        return pullRequestRepository.save(pr);
    }

    private ProviderUser persistUser(String login) {
        ProviderUser user = new ProviderUser();
        user.setNativeId(nextNativeId());
        user.setServerId(Objects.requireNonNull(provider.getId()));
        user.setLogin(login);
        user.setAvatarUrl("https://github.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(ProviderUser.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        return userRepository.save(user);
    }

    private PullRequestReviewThread persistThread(PullRequest pullRequest) {
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(nextNativeId());
        thread.setServerId(Objects.requireNonNull(provider.getId()));
        thread.setNodeId("PRRT_" + thread.getNativeId());
        thread.setPullRequest(pullRequest);
        thread.setPath("src/Main.java");
        thread.setLine(10);
        thread.setCreatedAt(at("10:00"));
        return threadRepository.save(thread);
    }

    private PullRequestReviewComment persistComment(
            PullRequest pullRequest,
            PullRequestReviewThread thread,
            ProviderUser author,
            @Nullable PullRequestReviewComment inReplyTo,
            String body,
            Instant createdAt) {
        PullRequestReviewComment comment = new PullRequestReviewComment();
        comment.setNativeId(nextNativeId());
        comment.setServerId(Objects.requireNonNull(provider.getId()));
        comment.setBody(body);
        comment.setPath("src/Main.java");
        comment.setLine(10);
        comment.setHtmlUrl(
                "https://github.com/acme/repo/pull/" + pullRequest.getNumber() + "#r" + comment.getNativeId());
        comment.setCommitId("head");
        comment.setOriginalCommitId("head");
        comment.setCreatedAt(createdAt);
        comment.setPullRequest(pullRequest);
        var submitted = new PullRequestReview();
        submitted.setServerId(Objects.requireNonNull(provider.getId()));
        submitted.setNativeId(nextNativeId());
        submitted.setPullRequest(pullRequest);
        submitted.setAuthor(author);
        submitted.setState(PullRequestReview.State.COMMENTED);
        submitted.setSubmittedAt(createdAt);
        comment.setReview(reviews.save(submitted));
        comment.setThread(thread);
        comment.setAuthor(author);
        comment.setInReplyTo(inReplyTo);
        return reviewCommentRepository.save(comment);
    }
}
