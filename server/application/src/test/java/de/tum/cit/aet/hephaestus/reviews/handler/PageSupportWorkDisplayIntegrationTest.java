package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class PageSupportWorkDisplayIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ProductReferenceQuery references;

    @Autowired
    IssueRepository issues;

    @Autowired
    ItemIndexService index;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SqlReadMeasurement reads;

    @Autowired
    PlatformTransactionManager transactions;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameTheCreatedSupportingWorkWithoutReadingAnotherWorkspace(IdentityProviderType provider) {
        var scenario = data.scenario();
        var workspace = scenario.workspace();
        var current = lookup.work(workspace, provider, true);
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=? AND connection_id=?",
                workspace.getId(),
                current.connectionId());
        var earlier = earlier(current, provider);
        var foreign = lookup.work(data.scenario().workspace(), provider, true);

        assertThat(Objects.requireNonNull(references
                                .items(workspace.getId(), List.of(earlier.itemId()))
                                .get(earlier.itemId()))
                        .reference())
                .isEqualTo(ProviderReference.UNAVAILABLE);
        WorkspaceRequest.run(Objects.requireNonNull(scenario.account().getId()), workspace, WorkspaceRole.OWNER, () -> {
            var single = reads.measure(() -> references.items(workspace.getId(), List.of(current.itemId())));
            var batch = reads.measure(() ->
                    references.items(workspace.getId(), List.of(current.itemId(), earlier.itemId(), foreign.itemId())));
            assertThat(batch.value()).containsOnlyKeys(current.itemId(), earlier.itemId());
            assertThat(batch.cost().statements()).isEqualTo(single.cost().statements());
            var named = Objects.requireNonNull(batch.value().get(earlier.itemId()));
            assertThat(named.id()).isEqualTo(Long.toString(earlier.itemId()));
            var reference = (ProviderReference.Visible) named.reference();
            assertThat(reference.title()).isEqualTo("Earlier work with the same concern");
            assertThat(reference.nativeLabel()).endsWith(provider == IdentityProviderType.GITHUB ? "#900" : "!900");
            assertThat(reference.url()).endsWith("/900");
        });
    }

    private ItemRef earlier(ItemRef current, IdentityProviderType provider) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> createEarlier(current, provider)));
    }

    private ItemRef createEarlier(ItemRef current, IdentityProviderType provider) {
        var original =
                issues.findById(Objects.requireNonNull(current.sourceId())).orElseThrow();
        var repository = Objects.requireNonNull(original.getRepository());
        if (provider == IdentityProviderType.GITLAB)
            WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repository.getId());
        var earlier = new PullRequest();
        earlier.setProviderId(original.getProviderId());
        earlier.setRepository(repository);
        earlier.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        earlier.setNumber(900);
        earlier.setTitle("Earlier work with the same concern");
        earlier.setBody("Earlier work.");
        earlier.setState(Issue.State.OPEN);
        earlier.setCreatedAt(Instant.now());
        earlier.setUpdatedAt(Instant.now());
        String repositoryUrl = Objects.requireNonNull(repository.getHtmlUrl());
        earlier.setHtmlUrl(
                repositoryUrl + (provider == IdentityProviderType.GITHUB ? "/pull/900" : "/-/merge_requests/900"));
        var stored = issues.saveAndFlush(earlier);
        return index.upsert(new ItemRegistration(
                current.workspaceId(), ScmItemEvents.PULL_REQUEST, stored.getId(), current.parentId(), null));
    }
}
