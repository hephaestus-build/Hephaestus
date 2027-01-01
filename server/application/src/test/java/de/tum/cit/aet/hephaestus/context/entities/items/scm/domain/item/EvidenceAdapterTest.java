package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubStoredWorkFixtures.over;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.commands.spi.ActionTargets;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService.IndexedItem;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class EvidenceAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long ITEM = 10;
    private static final long PARENT = 11;
    private static final long WORK = 100;
    private static final long REVIEW = 101;
    private static final long REPOSITORY = 200;
    private static final long PROVIDER = 300;
    private static final String SERVER = "https://scm.example.com";
    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);
    private static final ItemVersion VERSION = ScmVersion.pullRequest(BASE, HEAD, "Title", null);

    private final ItemIndexService index = mock(ItemIndexService.class);
    private final ScmItemQueryRepository selections = mock();
    private final ScmItemAccess items = new ScmItemAccess(
            index, mock(), selections, mock(), ScmLabelFixtures.manifests(), ScmLabelFixtures.descriptors());
    private final IssueRepository issues = mock(IssueRepository.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final PullRequestReviewRepository reviews = mock(PullRequestReviewRepository.class);
    private final RepositoryRepository repositories = mock(RepositoryRepository.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final Repository repository = new Repository();
    private final StoredWorkReader rows = spy(over(issues, pullRequests, reviews, repositories));
    private final EvidenceAdapter evidence = new EvidenceAdapter(items, rows, providers, ScmLabelFixtures.manifests());

    @BeforeEach
    void monitorTheRepository() {
        when(repositories.isConnected(WORKSPACE, 5L, REPOSITORY, true)).thenReturn(true);
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB, false, group/project/issues/23, github:5151#23",
        "GITHUB, true,  group/project#23,        github:5151#23",
        "GITLAB, false, group/project#23,        gitlab:5151#23",
        "GITLAB, true,  group/project!23,        gitlab:5151!23",
    })
    void shouldNameTheWorkAsItsProviderDoesWithTheCommitsOfTheVersion(
            IdentityProviderType type, boolean pullRequest, String subject, String target) {
        provider(type);
        stored(type, pullRequest);

        assertThat(place(VERSION)).contains(new Evidence.Place(5L, type.name(), SERVER, subject, 8720, BASE, HEAD));
        assertThat(evidence.work(WORKSPACE, ITEM))
                .contains(new Evidence.Work(5L, target, SERVER, "group/project", ITEM, null, Instant.EPOCH));
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, group/project#23", "GITLAB, group/project!23"})
    void shouldNameAPullRequestForAnActionAndFindItAgain(IdentityProviderType type, String subject) {
        provider(type);
        stored(type, true);
        var change = type == IdentityProviderType.GITHUB ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.MERGE_REQUEST;

        var address = evidence.address(WORKSPACE, ITEM).orElseThrow();

        assertThat(address)
                .isEqualTo(new ActionTargets.Address(
                        Objects.requireNonNull(IntegrationKind.of(type)), 5L, change.value(), "5151#23"));
        var repo = new StoredRepository(REPOSITORY, PROVIDER, 5151L, "group/project", null, null);
        doReturn(List.of(new ToolStoredRepositories.Monitored(1, 5, repo.path(), repo)))
                .when(rows)
                .monitored(WORKSPACE);
        doReturn(Optional.of(WORK)).when(rows).numbered(REPOSITORY, change, 23);
        var item = new ItemRef(WORKSPACE, ITEM, change, 5L);
        when(selections.work(WORKSPACE, 5L, List.of(item.kind().value()), WORK))
                .thenReturn(Optional.of(new ScmItemQueryRepository.Selection(
                        WORKSPACE, 5L, ITEM, item.kind().value())));
        assertThat(evidence.locate(WORKSPACE, 5L, address.kind(), address.item()))
                .contains(new ActionTargets.Located(ITEM, SERVER, subject, 8720));

        when(repositories.isConnected(WORKSPACE, 5L, REPOSITORY, true)).thenReturn(false);
        assertThat(evidence.address(WORKSPACE, ITEM)).isEmpty();
        assertThat(evidence.locate(WORKSPACE, 5L, address.kind(), address.item()))
                .isEmpty();
    }

    @Test
    void shouldNameNoIssueAndNoUnknownKeyForAnAction() {
        provider(IdentityProviderType.GITHUB);
        stored(IdentityProviderType.GITHUB, false);

        assertThat(evidence.address(WORKSPACE, ITEM)).isEmpty();
        assertThat(evidence.locate(WORKSPACE, 5L, "github.issue", "5151#23")).isEmpty();
        assertThat(evidence.locate(WORKSPACE, 5L, "github.pull_request", "group/project#23"))
                .isEmpty();
    }

    @Test
    void shouldReadOnlyTheHeadBoundToTheReviewedKindAndBase() {
        var kind = ScmItemEvents.PULL_REQUEST.value();
        assertThat(evidence.reviewedHead(kind, VERSION.value(), BASE)).isEqualTo(HEAD);
        assertThat(evidence.reviewedHead(ScmItemEvents.MERGE_REQUEST.value(), VERSION.value(), BASE))
                .isEqualTo(HEAD);
        assertThat(evidence.reviewedHead(ScmItemEvents.PULL_REQUEST_REVIEW.value(), VERSION.value(), BASE))
                .isNull();
        assertThat(evidence.reviewedHead(kind, VERSION.value(), null)).isNull();
        assertThat(evidence.reviewedHead(kind, VERSION.value(), HEAD)).isNull();
        assertThat(evidence.reviewedHead(ScmItemEvents.ISSUE.value(), VERSION.value(), BASE))
                .isNull();
        assertThat(evidence.reviewedHead(kind, VERSION.value() + "x", BASE)).isNull();
        assertThat(evidence.reviewedHead(kind, VERSION.value().repeat(10), BASE))
                .isNull();
    }

    @Test
    void shouldKeepTheTargetAndGiveTheNewPathWhenTheRepositoryWasRenamed() {
        provider(IdentityProviderType.GITLAB);
        stored(IdentityProviderType.GITLAB, true);
        var before = evidence.work(WORKSPACE, ITEM).orElseThrow();
        repository.setNameWithOwner("group/renamed");

        assertThat(place(VERSION).orElseThrow().subject()).isEqualTo("group/renamed!23");
        assertThat(evidence.work(WORKSPACE, ITEM)).hasValueSatisfying(now -> {
            assertThat(now.path()).isEqualTo("group/renamed");
            assertThat(now.target()).isEqualTo(before.target());
        });
    }

    @Test
    void shouldGiveTheWorkWithoutCommitsWhenTheVersionNamesNone() {
        provider(IdentityProviderType.GITHUB);
        stored(IdentityProviderType.GITHUB, false);

        assertThat(place(new ItemVersion("github.issue:v1:digest", null))).hasValueSatisfying(place -> {
            assertThat(place.base()).isNull();
            assertThat(place.head()).isNull();
        });
    }

    @Test
    void shouldGiveThePullRequestOfAReviewOnlyWhenItIsTheParentOfTheItem() {
        provider(IdentityProviderType.GITHUB);
        var work = work(new PullRequest());
        when(pullRequests.findStored(WORK)).thenReturn(Optional.of(work));
        var review = new PullRequestReview();
        review.setId(REVIEW);
        review.setNativeId(REVIEW);
        review.setServerId(PROVIDER);
        review.setState(PullRequestReview.State.APPROVED);
        review.setAuthor(new ProviderUser());
        review.setPullRequest(work);
        when(reviews.findAllByIdWithPeople(List.of(REVIEW))).thenReturn(List.of(review));
        item(ScmItemEvents.PULL_REQUEST_REVIEW);
        var parent = new ItemRef(WORKSPACE, PARENT, ScmItemEvents.PULL_REQUEST, 5L);
        when(index.parentId(new ItemRef(WORKSPACE, ITEM, ScmItemEvents.PULL_REQUEST_REVIEW, 5L)))
                .thenReturn(Optional.of(PARENT));
        when(selections.workRow(WORKSPACE, 5L, PARENT, parent.kind().value())).thenReturn(Optional.of(WORK));
        when(index.find(WORKSPACE, PARENT)).thenReturn(Optional.of(new IndexedItem(parent, false)));

        assertThat(place(VERSION).orElseThrow().subject()).isEqualTo("group/project#23");
        assertThat(evidence.work(WORKSPACE, ITEM).orElseThrow().itemId()).isEqualTo(PARENT);
        when(index.find(WORKSPACE, PARENT)).thenReturn(Optional.of(new IndexedItem(parent, true)));
        assertThat(evidence.work(WORKSPACE, ITEM)).isEmpty();
        var sibling = new ItemRef(WORKSPACE, PARENT, ScmItemEvents.PULL_REQUEST, 6L);
        when(index.find(WORKSPACE, PARENT)).thenReturn(Optional.of(new IndexedItem(sibling, false)));
        assertThat(evidence.work(WORKSPACE, ITEM)).isEmpty();
        var other = new ItemRef(WORKSPACE, PARENT, ScmItemEvents.PULL_REQUEST, 5L);
        when(selections.workRow(WORKSPACE, 5L, PARENT, other.kind().value())).thenReturn(Optional.of(WORK + 1));
        when(index.find(WORKSPACE, PARENT)).thenReturn(Optional.of(new IndexedItem(other, false)));
        assertThat(place(VERSION)).isEmpty();
    }

    private enum Obstacle {
        NOT_VISIBLE,
        NOT_STORED,
        DELETED,
        NOT_MONITORED,
        UNBOUND,
        WRONG_TOOL,
        NO_SOURCE_CONTROL
    }

    @ParameterizedTest
    @EnumSource(Obstacle.class)
    void shouldGiveNoPlaceWhenTheWorkspaceCannotReachTheWork(Obstacle obstacle) {
        provider(obstacle == Obstacle.NO_SOURCE_CONTROL ? IdentityProviderType.SLACK : IdentityProviderType.GITHUB);
        stored(IdentityProviderType.GITHUB, false);
        switch (obstacle) {
            case NOT_VISIBLE -> {
                var removed = new ItemRef(WORKSPACE, ITEM, ScmItemEvents.ISSUE, 5L);
                when(index.find(WORKSPACE, ITEM)).thenReturn(Optional.of(new IndexedItem(removed, true)));
            }
            case NOT_STORED -> when(issues.findStored(WORK)).thenReturn(Optional.empty());
            case DELETED -> {
                var deleted = work(new Issue());
                deleted.setDeletedAt(Instant.EPOCH);
                when(issues.findStored(WORK)).thenReturn(Optional.of(deleted));
            }
            case UNBOUND ->
                when(index.find(WORKSPACE, ITEM))
                        .thenReturn(Optional.of(
                                new IndexedItem(new ItemRef(WORKSPACE, ITEM, ScmItemEvents.ISSUE, null), false)));
            case WRONG_TOOL -> provider(IdentityProviderType.GITLAB);
            case NOT_MONITORED ->
                when(repositories.isConnected(WORKSPACE, 5L, REPOSITORY, true)).thenReturn(false);
            case NO_SOURCE_CONTROL -> {}
        }

        assertThat(place(VERSION)).isEmpty();
        assertThat(evidence.work(WORKSPACE, ITEM)).isEmpty();
    }

    private Optional<Evidence.Place> place(ItemVersion version) {
        return evidence.place(WORKSPACE, ITEM, version.value(), version.baseVersion());
    }

    private void provider(IdentityProviderType type) {
        when(providers.findById(PROVIDER))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(PROVIDER, type, SERVER)));
    }

    private void stored(IdentityProviderType type, boolean pullRequest) {
        if (pullRequest) {
            when(pullRequests.findStored(WORK)).thenReturn(Optional.of(work(new PullRequest())));
            item(type == IdentityProviderType.GITHUB ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.MERGE_REQUEST);
        } else {
            when(issues.findStored(WORK)).thenReturn(Optional.of(work(new Issue())));
            item(type == IdentityProviderType.GITHUB ? ScmItemEvents.ISSUE : ScmItemEvents.WORK_ITEM);
        }
    }

    private <T extends GitHubWork> T work(T work) {
        repository.setId(REPOSITORY);
        repository.setNativeId(5151L);
        repository.setServerId(PROVIDER);
        repository.setNameWithOwner("group/project");
        work.setId(WORK);
        work.setNativeId(8720L);
        work.setNumber(23);
        work.setRepository(repository);
        work.setCreatedAt(Instant.EPOCH);
        return work;
    }

    private void item(ItemKind kind) {
        var item = new ItemRef(WORKSPACE, ITEM, kind, 5L);
        when(selections.workRow(WORKSPACE, 5L, ITEM, kind.value()))
                .thenReturn(Optional.of(kind.equals(ScmItemEvents.PULL_REQUEST_REVIEW) ? REVIEW : WORK));
        when(index.find(WORKSPACE, ITEM)).thenReturn(Optional.of(new IndexedItem(item, false)));
    }
}
