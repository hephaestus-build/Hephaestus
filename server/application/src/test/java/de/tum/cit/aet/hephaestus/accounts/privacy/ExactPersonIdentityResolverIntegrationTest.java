package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

class ExactPersonIdentityResolverIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private List<SourcePeople> sourceHolders;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ExactPersonIdentityResolver resolver;

    @Autowired
    private ScmCaptureConsent captureConsent;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository links;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private PlatformTransactionManager transactions;

    /**
     * A supplied provider that commits after the provider rows were read is checked by its own row, so an identity that
     * breaks its rules is refused for that reason, as a lookup of the row refused it before.
     */
    @Test
    void shouldCheckAProviderCommittedAfterTheProviderRowsByItsOwnRow() {
        // Far above the identity sequence, so no provider that a later test creates can take this id.
        long late = ThreadLocalRandom.current().nextLong(1L << 60, Long.MAX_VALUE);
        var writer = new TransactionTemplate(transactions);
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var reader = new TransactionTemplate(transactions);
        reader.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var inserted = new AtomicBoolean();
        var orderedJdbc = new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource())) {
            @Override
            public <T extends @Nullable Object> List<T> query(
                    String sql, RowMapper<T> rowMapper, @Nullable Object @Nullable ... args) {
                List<T> rows = super.query(sql, rowMapper, args);
                if (sql.contains("FROM identity_provider WHERE type IN") && inserted.compareAndSet(false, true))
                    writer.executeWithoutResult(status -> jdbc.update(
                            "INSERT INTO identity_provider(id,type,server_url) VALUES (?, 'GITHUB', ?)",
                            late,
                            "https://" + UUID.randomUUID() + ".example.com"));
                return rows;
            }
        };
        var resolverAtReadCommitted = new ExactPersonIdentityResolver(
                orderedJdbc,
                new StaticListableBeanFactory().getBeanProvider(PersonSourceIdentityContributor.class),
                List.of());

        assertThatThrownBy(() -> reader.executeWithoutResult(
                        status -> resolverAtReadCommitted.accountFor(new PersonIdentity(late, "42", "team"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Only Slack and Outline identities accept a native workspace id");
    }

    @Test
    void shouldResolveAnEquivalentProviderCommittedBetweenReadsAtReadCommitted() {
        String host = UUID.randomUUID() + ".example.com";
        var canonical = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        var alias = new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host + ":443/");
        var writer = new TransactionTemplate(transactions);
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var reader = new TransactionTemplate(transactions);
        reader.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        var orderedJdbc = new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource())) {
            @Override
            public <T extends @Nullable Object> List<T> query(
                    String sql, RowMapper<T> rowMapper, @Nullable Object @Nullable ... args) {
                List<T> rows = super.query(sql, rowMapper, args);
                if (sql.contains("FROM identity_provider WHERE type IN") && alias.getId() == null) {
                    writer.executeWithoutResult(status -> providers.saveAndFlush(alias));
                }
                return rows;
            }
        };
        var beans = new StaticListableBeanFactory();
        var resolverAtReadCommitted = new ExactPersonIdentityResolver(
                orderedJdbc, beans.getBeanProvider(PersonSourceIdentityContributor.class), List.of());
        var scope = Objects.requireNonNull(reader.execute(
                status -> resolverAtReadCommitted.resolve(null, List.of(identity(canonical, "42", null)))));

        assertThat(scope.identities())
                .containsExactlyInAnyOrder(identity(canonical, "42", null), identity(alias, "42", null));
    }

    @Test
    void shouldResolveDeclaredSourceBucketsWithoutKnowingTheContributorsItemKinds() {
        var account = accounts.saveAndFlush(new Account("scope-" + UUID.randomUUID()));
        var beans = new StaticListableBeanFactory();
        beans.addBean("conversation", contributor(PersonSourceScope.CONVERSATIONS, List.of(5L, 2L, 5L)));
        beans.addBean("document", contributor(PersonSourceScope.DOCUMENTS, List.of(11L)));
        beans.addBean("scm", contributor(PersonSourceScope.SCM_SOURCES, List.of(13L)));
        // The work of a team stays with the team: its ids reach no bucket of an erasure.
        beans.addBean("team", contributor(PersonSourceScope.TEAM_ITEMS, List.of(17L)));
        var declared = new ExactPersonIdentityResolver(
                jdbc, beans.getBeanProvider(PersonSourceIdentityContributor.class), List.of());
        var scope = declared.resolve(Objects.requireNonNull(account.getId()), List.of());
        assertThat(scope.conversationIds()).containsExactly(2L, 5L);
        assertThat(scope.outlineDocumentIds()).containsExactly(11L);
        assertThat(scope.scmArtifactIds()).containsExactly(13L);
    }

    private static PersonSourceIdentityContributor contributor(PersonSourceScope scope, List<Long> sourceIds) {
        return new PersonSourceIdentityContributor() {
            @Override
            public PersonSourceScope scope() {
                return scope;
            }

            @Override
            public Set<String> itemKinds() {
                return Set.of("another.item");
            }

            @Override
            public List<Long> sourceIds(PersonScope person) {
                return sourceIds;
            }
        };
    }

    @Test
    void shouldPreviewAndExportEveryRegisteredStoreForGitLabOnlyPerson() {
        var provider = provider(IdentityProviderType.GITLAB);
        var user = user(provider, 42);
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var snapshot = personData.preview(administratorId, null, List.of(identity(provider, "42", null)));
        var export = PersonDataBundles.of(
                personData, transactionManager, snapshot.request().getId());
        Set<String> exportedStores = new TreeSet<>();
        export.path("stores").propertyNames().forEach(exportedStores::add);
        Map<String, Long> counts =
                new ObjectMapper().readValue(snapshot.request().getCountsJson(), new TypeReference<>() {});
        assertThat(exportedStores).containsExactlyInAnyOrderElementsOf(counts.keySet());
        counts.forEach((store, count) -> assertThat(
                        (long) export.path("stores").path(store).size())
                .as("Frozen preview/export parity for %s", store)
                .isEqualTo(count));
        assertThat(export.path("stores").path("user").size()).isEqualTo(1);
        assertThat(export.path("stores").path("user").get(0).path("id").asLong())
                .isEqualTo(user.getId());
        personData.requestErasure(snapshot.request().getId(), administratorId, true, false);
        ErasureFixtures.run(personData, snapshot.request().getId());
        var receipt = personData.get(snapshot.request().getId()).request();
        assertThat(receipt.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        Map<String, Long> completed = PersonDataReceiptCounts.of(new ObjectMapper(), receipt.getCompletedJson());
        assertThat(completed.keySet()).containsExactlyInAnyOrderElementsOf(exportedStores);
        assertThat(receipt.getScopeJson()).isNull();
        assertThat(receipt.getSelectionsJson()).isNull();
        assertThat(users.findById(user.getId()).orElseThrow().getLogin()).startsWith("erased:");
        personData.requestErasure(snapshot.request().getId(), administratorId, true, false);
        ErasureFixtures.run(personData, snapshot.request().getId());
        assertThat(personData.get(snapshot.request().getId()).request().getCompletedJson())
                .isEqualTo(receipt.getCompletedJson());
    }

    @Test
    void shouldResolveEquivalentProviderOriginsUsingOnlyExactNativeKeys() {
        String host = UUID.randomUUID() + ".example.com";
        var canonical = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        var alias = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITLAB, "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/"));
        var target = user(canonical, 42);
        var aliasTarget = user(alias, 42);
        var unrelated = user(alias, 84);
        var denied = new Account("not-a-resolution-key");
        denied.setAiChoice(AiChoice.NO_AI);
        denied.setAiChoiceAt(Instant.now());
        var account = accounts.saveAndFlush(denied);
        link(account, canonical, "42", null);

        var expected = List.of(identity(canonical, "42", null), identity(alias, "42", null));
        assertThat(resolver.accountFor(identity(alias, "42", null))).contains(Objects.requireNonNull(account.getId()));
        assertThat(resolver.accountFor(identity(alias, "84", null))).isEmpty();
        assertThatThrownBy(() -> captureConsent.require(List.of(aliasTarget)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        var providerScope = resolver.resolve(null, List.of(identity(alias, "42", null)));
        assertThat(providerScope.accountId()).isEqualTo(account.getId());
        assertThat(providerScope.identities()).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(providerScope.userIds())
                .containsExactlyInAnyOrder(target.getId(), aliasTarget.getId())
                .doesNotContain(unrelated.getId());
        assertThat(resolver.resolve(account.getId(), List.of()).identities())
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void shouldRejectAnotherAccountsExactNativeLinkOnAnEquivalentProviderOrigin() {
        String host = UUID.randomUUID() + ".example.com";
        var canonical = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        var alias =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "HTTPS://" + host + ":443/"));
        var first = accounts.saveAndFlush(new Account("first"));
        var second = accounts.saveAndFlush(new Account("second"));
        link(first, canonical, "42", null);
        link(second, alias, "42", null);
        assertThatThrownBy(() -> resolver.accountFor(identity(canonical, "42", null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        assertThatThrownBy(() -> resolver.resolve(null, List.of(identity(canonical, "42", null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        assertThatThrownBy(() -> resolver.resolve(first.getId(), List.of()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        // A caller that takes the conflict as an answer still commits its own transaction.
        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        status -> assertThatThrownBy(() -> resolver.accountFor(identity(canonical, "42", null)))
                                .isInstanceOf(ResponseStatusException.class));
    }

    @Test
    void shouldHaveExactlyOneSourceAttributionOwnerForEachShippedItemKind() {
        var kinds = sourceHolders.stream()
                .flatMap(owner -> owner.itemKinds().stream())
                .toList();
        assertThat(kinds)
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrder(
                        "scm.issue",
                        "scm.pull_request",
                        "scm.pull_request_review",
                        "scm.repository",
                        "scm.file",
                        "chat.thread",
                        "docs.document",
                        "design.board",
                        "team.board",
                        "team.model");
    }

    @Test
    void shouldResolveAssignedRequestedAndCommitRelatedSourcesByStableUserKeys() {
        var provider = provider(IdentityProviderType.GITLAB);
        var target = user(provider, 42);
        var other = user(provider, 84);
        var seed = new SchemaRowSeeder(jdbc);
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("source-privacy"));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        long repositoryId = 995201L;
        seed.insert(
                "repository",
                Map.of(
                        "id",
                        repositoryId,
                        "provider_id",
                        provider.getId(),
                        "native_id",
                        repositoryId,
                        "name",
                        "source-repository",
                        "name_with_owner",
                        "other/source-repository"));
        seed.insert(
                "repository_to_monitor",
                Map.of("id", 995201L, "native_id", repositoryId, "workspace_id", workspaceId, "generated_paths", "[]"));
        seed.insert(
                "connection",
                Map.of(
                        "id",
                        995207L,
                        "workspace_id",
                        workspaceId,
                        "kind",
                        "GITLAB",
                        "state",
                        "ACTIVE",
                        "gitlab_group_id",
                        42L,
                        "server_url",
                        provider.getServerUrl(),
                        "origin",
                        ScmOrigin.of(provider.getServerUrl()).orElseThrow(),
                        "config",
                        "{\"mode\":\"GITLAB\"}"));
        for (long sourceId : List.of(995202L, 995203L, 995204L, 995205L, 995208L)) {
            var source = new HashMap<String, Object>(Map.of(
                    "id",
                    sourceId,
                    "provider_id",
                    provider.getId(),
                    "native_id",
                    sourceId,
                    "repository_id",
                    repositoryId,
                    "author_id",
                    other.getId(),
                    "issue_type",
                    "PULL_REQUEST",
                    "number",
                    sourceId,
                    "state",
                    "OPEN"));
            source.putAll(Map.of(
                    "is_draft",
                    false,
                    "is_merged",
                    false,
                    "commits",
                    0,
                    "additions",
                    0,
                    "deletions",
                    0,
                    "changed_files",
                    0));
            seed.insert("issue", source);
        }
        jdbc.update("INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)", 995202L, target.getId());
        jdbc.update(
                "INSERT INTO pull_request_requested_reviewers(pull_request_id,user_id) VALUES" + " (?,?)",
                995203L,
                target.getId());
        seed.insert(
                "git_commit",
                Map.of(
                        "id",
                        995206L,
                        "repository_id",
                        repositoryId,
                        "sha",
                        "1234567890123456789012345678901234567890",
                        "author_id",
                        other.getId(),
                        "committer_id",
                        target.getId()));
        jdbc.update("INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)", 995206L, 995204L);
        for (var contributor : Map.of("COMMITTER", target, "AUTHOR", other).entrySet())
            jdbc.update(
                    "INSERT INTO commit_contributor(commit_id,user_id,role,name,email,ordinal) VALUES (?,?,?,?,?,0)",
                    995206L,
                    contributor.getValue().getId(),
                    contributor.getKey(),
                    " " + contributor.getKey() + " In Git ",
                    contributor.getKey() + "@example.com");
        seed.insert(
                "pull_request_review_thread",
                Map.of(
                        "id",
                        995209L,
                        "native_id",
                        995209L,
                        "provider_id",
                        provider.getId(),
                        "pull_request_id",
                        995208L,
                        "resolved_by_id",
                        target.getId(),
                        "state",
                        "RESOLVED"));
        var scope = resolver.resolve(null, List.of(identity(provider, "42", null)));
        assertThat(scope.userIds()).containsExactly(target.getId());
        assertThat(scope.names())
                .as("a review also reads the name that Git records")
                .containsExactlyInAnyOrder(target.getLogin(), "COMMITTER In Git");
        assertThat(scope.scmArtifactIds())
                .containsExactly(995202L, 995203L, 995204L, 995208L)
                .doesNotContain(995205L);
        assertThat(resolver.resolve(null, List.of(identity(provider, "84", null)))
                        .scmArtifactIds())
                .contains(995205L);
        var owner = sourceHolders.stream()
                .filter(candidate -> candidate.itemKinds().contains("scm.pull_request"))
                .findFirst()
                .orElseThrow();
        var requested = List.of(995204L, 995205L);
        var visible = owner.identitiesForSources(workspaceId, "scm.pull_request", requested);
        assertThat(visible).containsOnlyKeys(995204L, 995205L);
        assertThat(visible.get(995204L))
                .containsExactlyInAnyOrder(identity(provider, "42", null), identity(provider, "84", null));
        assertThat(visible.get(995205L)).containsExactly(identity(provider, "84", null));

        var retained =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("retained-source-privacy")));
        long retainedId = Objects.requireNonNull(retained.getId());
        jdbc.update(
                "INSERT INTO item(workspace_id,kind,source_id) VALUES (?,'scm.pull_request',?)", retainedId, 995204L);
        var retainedSources = owner.identitiesForSources(retainedId, "scm.pull_request", requested);
        assertThat(retainedSources.get(995204L)).containsExactlyInAnyOrderElementsOf(visible.get(995204L));
        assertThat(retainedSources.get(995205L)).isEmpty();
        jdbc.update(
                "DELETE FROM item WHERE workspace_id=? AND kind='scm.pull_request' AND source_id=?",
                retainedId,
                995204L);

        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var erasure = TestErasure.of(beans).only("user").build();
        var request = erasure.preview(administratorId, null, List.of(identity(provider, "42", null)));
        erasure.requestErasure(request.request().getId(), administratorId, true, false);
        for (long sourceId : scope.scmArtifactIds()) {
            assertThat(sources.isSuppressed(workspaceId, "scm.pull_request", sourceId))
                    .isTrue();
            assertThat(sources.isSuppressed(-1, "scm.pull_request", sourceId)).isFalse();
        }
        assertThat(sources.isSuppressed(workspaceId, "scm.pull_request", 995205L))
                .isFalse();
        ErasureFixtures.run(erasure, request.request().getId());
        assertThat(erasure.get(request.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(users.findById(other.getId()).orElseThrow().getLogin()).doesNotStartWith("erased:");
        jdbc.update("DELETE FROM commit_pull_request WHERE commit_id=?", 995206L);
        jdbc.update("DELETE FROM git_commit WHERE id=?", 995206L);
        jdbc.update("DELETE FROM issue_assignee WHERE issue_id=?", 995202L);
        jdbc.update("DELETE FROM pull_request_requested_reviewers WHERE pull_request_id=?", 995203L);
        jdbc.update("DELETE FROM pull_request_review_thread WHERE id=?", 995209L);
        jdbc.update("DELETE FROM issue WHERE repository_id=?", repositoryId);
        jdbc.update("DELETE FROM repository_to_monitor WHERE native_id=?", repositoryId);
        jdbc.update("DELETE FROM repository WHERE id=?", repositoryId);
    }

    @Test
    void shouldResolveGitLabOnlyPersonWithoutAnAccount() {
        var provider = provider(IdentityProviderType.GITLAB);
        var user = user(provider, 42);
        var identity = identity(provider, "42", null);

        var scope = resolver.resolve(null, List.of(identity));

        assertThat(scope.accountId()).isNull();
        assertThat(scope.identities()).containsExactly(identity);
        assertThat(scope.userIds()).containsExactly(user.getId());
    }

    @Test
    void shouldStopWhenABareLoginOriginCouldJoinTwoGitLabPaths() {
        String origin = "https://" + UUID.randomUUID() + ".example.test";
        var first = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin + "/a"));
        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin + "/b"));
        var bare = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));

        assertThatThrownBy(() -> resolver.resolve(null, List.of(identity(first, "42", null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("multiple paths");
        assertThatThrownBy(() -> resolver.accountFor(identity(bare, "42", null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("multiple paths");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopAccountErasureWhenTwoPeopleShareACopyKeyAcrossGitLabPaths(boolean hasRootLogin) {
        String origin = "https://" + UUID.randomUUID() + ".example.test";
        var first = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin + "/a"));
        var second = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin + "/b"));
        if (hasRootLogin) providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin + ":443/"));
        var account = accounts.saveAndFlush(new Account("First group"));
        link(account, first, "42", null);
        link(accounts.saveAndFlush(new Account("Second group")), second, "42", null);

        assertThatThrownBy(() -> resolver.resolve(account.getId(), List.of()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("multiple paths");
        assertThatThrownBy(() -> resolver.accountFor(identity(first, "42", null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("multiple paths");
    }

    @Test
    void shouldKeepEqualNativeIdsInDifferentProviderInstancesSeparate() {
        var first = provider(IdentityProviderType.GITLAB);
        var second = provider(IdentityProviderType.GITLAB);
        var selected = user(first, 42);
        var other = user(second, 42);
        // Equal contact details are not ownership proof.
        selected.setEmail("same@example.com");
        selected.setName("Selected Person");
        other.setEmail("same@example.com");
        users.saveAllAndFlush(List.of(selected, other));

        var scope = resolver.resolve(null, List.of(identity(first, "42", null)));

        assertThat(scope.names()).containsExactlyInAnyOrder(selected.getLogin(), "Selected Person");
        assertThat(scope.userIds()).containsExactly(selected.getId()).doesNotContain(other.getId());
    }

    @Test
    void shouldIncludeDisabledLinksWhenResolvingEveryLinkedNativeProfile() {
        var github = provider(IdentityProviderType.GITHUB);
        var gitlab = provider(IdentityProviderType.GITLAB);
        var first = user(github, 42);
        var second = user(gitlab, 84);
        var account = accounts.saveAndFlush(new Account("Subject"));
        link(account, github, "42", null);
        var disabled = link(account, gitlab, "84", null);
        disabled.setDisabledAt(Instant.now());
        links.saveAndFlush(disabled);
        assertThat(resolver.accountFor(identity(gitlab, "84", null))).contains(Objects.requireNonNull(account.getId()));

        var scope = resolver.resolve(null, List.of(identity(github, "42", null)));

        assertThat(scope.accountId()).isEqualTo(account.getId());
        assertThat(scope.identities())
                .containsExactlyInAnyOrder(identity(github, "42", null), identity(gitlab, "84", null));
        assertThat(scope.userIds()).containsExactlyInAnyOrder(first.getId(), second.getId());
    }

    /**
     * Every capture of a contributor's work asks for their account, once per source. The provider rows are read once
     * for that question, and the identity is validated against them, with no lookup of its own provider row.
     */
    @Test
    void shouldReadTheProviderRowsOnceWhenFindingTheAccountOfAnIdentity() {
        var github = provider(IdentityProviderType.GITHUB);
        var account = accounts.saveAndFlush(new Account("Measured account"));
        link(account, github, "42", null);

        long started = System.nanoTime();
        var read = reads.measure(() -> resolver.accountFor(identity(github, "42", null)));
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(read.value()).contains(Objects.requireNonNull(account.getId()));
        assertThat(read.sql())
                .filteredOn(sql -> sql.contains("FROM identity_provider"))
                .hasSize(1);
        assertThat(read.sql())
                .filteredOn(sql -> sql.contains("FROM identity WHERE provider_id"))
                .hasSize(1);
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void shouldResolveOnlyTheLinkedNativeProfileWhenAnotherProfileExists() {
        var github = provider(IdentityProviderType.GITHUB);
        var selected = user(github, 42);
        var other = user(github, 84);
        var account = accounts.saveAndFlush(new Account("Selected account"));
        link(account, github, "42", null);
        assertThat(resolver.accountFor(identity(github, "42", null))).contains(Objects.requireNonNull(account.getId()));

        var scope = resolver.resolve(account.getId(), List.of());
        assertThat(scope.accountId()).isEqualTo(account.getId());
        assertThat(scope.identities()).containsExactly(identity(github, "42", null));
        assertThat(scope.userIds()).containsExactly(selected.getId()).doesNotContain(other.getId());
        assertThat(users.findById(selected.getId())).isPresent();
        assertThat(users.findById(other.getId())).isPresent();
    }

    @Test
    void shouldStopWhenAnIdentityBelongsToAnotherAccount() {
        var github = provider(IdentityProviderType.GITHUB);
        var account = accounts.saveAndFlush(new Account("Requested subject"));
        var other = accounts.saveAndFlush(new Account("Other person"));
        link(other, github, "42", null);

        assertThatThrownBy(() -> resolver.resolve(account.getId(), List.of(identity(github, "42", null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409")
                .hasMessageContaining("different accounts");
        assertThat(links.findActiveByAccountId(Objects.requireNonNull(other.getId())))
                .hasSize(1);
    }

    @Test
    void shouldStopWhenTwoSuppliedIdentitiesBelongToDifferentAccounts() {
        var github = provider(IdentityProviderType.GITHUB);
        var first = accounts.saveAndFlush(new Account("First"));
        var second = accounts.saveAndFlush(new Account("Second"));
        link(first, github, "42", null);
        link(second, github, "84", null);

        assertThatThrownBy(() ->
                        resolver.resolve(null, List.of(identity(github, "42", null), identity(github, "84", null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
    }

    @Test
    void shouldRequireSlackTeamAndKeepNativeWorkspaceIdsSeparate() {
        var slack = provider(IdentityProviderType.SLACK);
        String subject = "U" + UUID.randomUUID();
        var first = accounts.saveAndFlush(new Account("First Slack person"));
        var second = accounts.saveAndFlush(new Account("Second Slack person"));
        link(first, slack, subject, "T1");
        link(second, slack, subject, "T2");

        assertThat(resolver.resolve(null, List.of(identity(slack, subject, "T1")))
                        .accountId())
                .isEqualTo(first.getId());
        assertThat(resolver.resolve(null, List.of(identity(slack, subject, "T2")))
                        .accountId())
                .isEqualTo(second.getId());
        assertThatThrownBy(() -> resolver.resolve(null, List.of(identity(slack, subject, null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("native Slack workspace id");
    }

    @Test
    @Transactional
    void shouldRejectATeamOnAnotherSlackInstanceEvenWithAnExactSubject() {
        var other = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.SLACK, "https://" + UUID.randomUUID() + ".example.test"));
        var identity = identity(other, "U42", "T1");

        assertThatThrownBy(() -> resolver.accountFor(identity))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("configured https://slack.com provider instance");
    }

    @Test
    void shouldResolveOutlineWithoutAnScmActor() {
        var outline = provider(IdentityProviderType.OUTLINE);
        var identity = identity(outline, UUID.randomUUID().toString(), null);
        var scope = resolver.resolve(null, List.of(identity));
        assertThat(scope.identities()).containsExactly(identity);
        assertThat(scope.userIds()).isEmpty();
        assertThat(scope.accountId()).isNull();
    }

    @Test
    void shouldRejectMissingOrNoncanonicalKeysInsteadOfMatchingLogins() {
        var gitlab = provider(IdentityProviderType.GITLAB);
        user(gitlab, 42);
        for (String subject : List.of(
                "042", "+42", "0", "-42", "alice", "42@example.com", "9223372036854775808", "99999999999999999999")) {
            assertThatThrownBy(() -> resolver.resolve(null, List.of(identity(gitlab, subject, null))))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("native numeric user id");
        }
        assertThatThrownBy(() -> resolver.resolve(null, List.of()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("exact provider identity");
        assertThatThrownBy(() -> resolver.resolve(Long.MAX_VALUE, List.of()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("account id does not exist");
        assertThatThrownBy(() -> resolver.resolve(null, List.of(new PersonIdentity(Long.MAX_VALUE, "42", null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("provider instance id does not exist");
    }

    private IdentityProvider provider(IdentityProviderType type) {
        if (type == IdentityProviderType.SLACK)
            return IdentityProviderFixtures.provider(providers, type, "https://slack.com");
        return providers.saveAndFlush(new IdentityProvider(type, "https://" + UUID.randomUUID() + ".example.com"));
    }

    private User user(IdentityProvider provider, long nativeId) {
        return users.saveAndFlush(TestUserFactory.createUser(nativeId, "privacy-" + UUID.randomUUID(), provider));
    }

    private static PersonIdentity identity(IdentityProvider provider, String subject, @Nullable String teamId) {
        return new PersonIdentity(Objects.requireNonNull(provider.getId()), subject, teamId);
    }

    private Identity link(Account account, IdentityProvider provider, String subject, @Nullable String teamId) {
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId(teamId == null ? "" : teamId);

        return links.saveAndFlush(link);
    }

    @Test
    void shouldResolveOutlineOAuthWorkspaceKeysWithoutLosingTheLinkedAccount() {
        var outline = provider(IdentityProviderType.OUTLINE);
        var account = accounts.saveAndFlush(new Account("Outline person"));
        String subject = UUID.randomUUID().toString();
        link(account, outline, subject, "outline-workspace");
        var scope = resolver.resolve(null, List.of(identity(outline, subject, null)));
        assertThat(scope.accountId()).isEqualTo(account.getId());
        assertThat(scope.identities())
                .containsExactlyInAnyOrder(
                        identity(outline, subject, null), identity(outline, subject, "outline-workspace"));
        assertThat(resolver.resolve(account.getId(), List.of()).identities())
                .containsExactlyInAnyOrderElementsOf(scope.identities());
    }

    @Test
    void shouldRequireAnUnambiguousOutlineOwnerAtTheRequestedScope() {
        var outline = provider(IdentityProviderType.OUTLINE);
        var first = accounts.saveAndFlush(new Account("First Outline person"));
        var second = accounts.saveAndFlush(new Account("Second Outline person"));
        String subject = UUID.randomUUID().toString();
        link(first, outline, subject, "outline-workspace-a");
        link(second, outline, subject, "outline-workspace-b");
        var firstTeam = identity(outline, subject, "outline-workspace-a");
        var scope = resolver.resolve(null, List.of(firstTeam));
        assertThat(scope.accountId()).isEqualTo(first.getId());
        assertThat(scope.identities()).containsExactly(firstTeam);
        assertThat(resolver.resolve(scope.accountId(), scope.identities())).isEqualTo(scope);
        assertThatThrownBy(() -> resolver.resolve(null, List.of(identity(outline, subject, null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
    }
}
