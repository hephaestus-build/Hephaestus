package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuetype.GitLabIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * A GitLab sync asks GitLab with no transaction open, then writes what it received. A transaction open across the
 * request would hold a pooled connection, also while the sync waits for GitLab's rate limit.
 */
@DisplayName("GitLab sync outside transactions")
class GitLabSyncOutsideTransactionsIntegrationTest extends BaseIntegrationTest {

    private static final String SERVER = "https://gitlab.outside.example.test";
    private static final String OTHER_SERVER = "https://gitlab.twin.example.test";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private JdbcTemplate jdbc;

    // A plain mock, not a @MockitoBean: the service below is built over it, so the shared context stays unchanged.
    private final GitLabGraphQlClientProvider clients = mock(GitLabGraphQlClientProvider.class);

    private final RepositorySources repositorySources = mock(RepositorySources.class);

    /** Each request to GitLab: the thread that sent it, and whether that thread had a transaction open. */
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    /** GitLab's answers, in the order the sync asks. */
    private final Queue<String> answers = new ConcurrentLinkedQueue<>();

    private record Request(String thread, boolean inTransaction) {}

    private final long scopeId = (UUID.randomUUID().hashCode() & 0x7fffffffL) + 1L;
    private Organization group = new Organization();

    @BeforeEach
    void groupAndGitLab() {
        String unique = UUID.randomUUID().toString();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, SERVER)));
        var organization = new Organization();
        organization.setNativeId(Unique.id());
        organization.setLogin("outside-group-" + unique);
        organization.setHtmlUrl(SERVER + "/outside-group-" + unique);
        organization.setProviderId(Objects.requireNonNull(provider.getId()));
        group = organizations.saveAndFlush(organization);
        when(repositorySources.providerId(scopeId, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(Objects.requireNonNull(provider.getId())));

        // A filter answers from the script, so no request leaves the test.
        WebClient gitlab = WebClient.builder()
                .baseUrl(SERVER + "/api/graphql")
                .filter((request, next) -> {
                    requests.add(new Request(
                            Thread.currentThread().getName(),
                            TransactionSynchronizationManager.isActualTransactionActive()));
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(Objects.requireNonNull(answers.poll(), "GitLab was asked more than the test answers"))
                            .build());
                })
                .build();
        HttpGraphQlClient client = HttpGraphQlClient.builder(gitlab)
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/gitlab/operations/"),
                                new ClassPathResource("graphql/gitlab/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"))))
                .build();
        when(clients.forScope(eq(scopeId), any())).thenReturn(client);
        when(clients.forConnection(eq(scopeId), any(), any())).thenReturn(client);
    }

    @Test
    void shouldAskGitLabWithNoTransactionOpenAndStoreTheIssueTypes() {
        String listed = "gid://gitlab/WorkItems::Type/listed-" + group.getId();
        String gone = "gid://gitlab/WorkItems::Type/gone-" + group.getId();
        jdbc.update(
                "INSERT INTO issue_type(native_id,name,color,is_enabled,organization_id,last_sync_at) VALUES"
                        + " (?,?,?,true,?,now())",
                gone,
                "Requirement",
                "GRAY",
                group.getId());
        answers.add("""
                {"data":{"group":{"id":"gid://gitlab/Group/%d","workItemTypes":{"nodes":[{"id":"%s","name":"Task","iconName":"issue-type-task"}]}}}}
                """.formatted(group.getNativeId(), listed));

        int synced = issueTypes().syncIssueTypesForGroup(scopeId, group.getLogin());

        assertThat(synced).isEqualTo(1);
        assertThat(requests).containsExactly(new Request(Thread.currentThread().getName(), false));
        assertThat(enabled(listed, group.getId())).isTrue();
        assertThat(enabled(gone, group.getId())).isFalse();
    }

    @Test
    void shouldKeepEachInstancesOwnIssueTypeWhenBothHaveTheSameTypeId() {
        var otherInstance = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, OTHER_SERVER)
                .orElseGet(
                        () -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, OTHER_SERVER)));
        var twin = new Organization();
        twin.setNativeId(group.getNativeId());
        twin.setLogin(group.getLogin());
        twin.setHtmlUrl(OTHER_SERVER + "/" + group.getLogin());
        twin.setProviderId(Objects.requireNonNull(otherInstance.getId()));
        twin = organizations.saveAndFlush(twin);
        // GitLab's system-defined types have the same global id on every instance.
        String system = "gid://gitlab/WorkItems::Type/1";
        jdbc.update(
                "INSERT INTO issue_type(native_id,name,color,is_enabled,organization_id,last_sync_at) VALUES"
                        + " (?,?,?,true,?,now())",
                system,
                "Issue",
                "BLUE",
                twin.getId());
        answers.add("""
                {"data":{"group":{"id":"gid://gitlab/Group/%d","workItemTypes":{"nodes":[{"id":"%s","name":"Task","iconName":"issue-type-task"}]}}}}
                """.formatted(group.getNativeId(), system));

        int synced = issueTypes().syncIssueTypesForGroup(scopeId, group.getLogin());

        assertThat(synced).isEqualTo(1);
        assertThat(name(system, group.getId())).isEqualTo("Task");
        assertThat(name(system, twin.getId())).isEqualTo("Issue");
    }

    @Test
    void shouldKeepTheIssueTypesWhenAnotherGroupAnswersOnThePath() {
        String known = "gid://gitlab/WorkItems::Type/known-" + group.getId();
        jdbc.update(
                "INSERT INTO issue_type(native_id,name,color,is_enabled,organization_id,last_sync_at) VALUES"
                        + " (?,?,?,true,?,now())",
                known,
                "Task",
                "BLUE",
                group.getId());
        answers.add("""
                {"data":{"group":{"id":"gid://gitlab/Group/%d","workItemTypes":{"nodes":[]}}}}
                """.formatted(group.getNativeId() + 1));

        assertThat(issueTypes().syncIssueTypesForGroup(scopeId, group.getLogin()))
                .isZero();

        assertThat(enabled(known, group.getId())).isTrue();
    }

    private @Nullable Boolean enabled(String nativeId, long organizationId) {
        return jdbc.queryForObject(
                "SELECT is_enabled FROM issue_type WHERE native_id = ? AND organization_id = ?",
                Boolean.class,
                nativeId,
                organizationId);
    }

    private @Nullable String name(String nativeId, long organizationId) {
        return jdbc.queryForObject(
                "SELECT name FROM issue_type WHERE native_id = ? AND organization_id = ?",
                String.class,
                nativeId,
                organizationId);
    }

    private GitLabIssueTypeSyncService issueTypes() {
        return transactional(
                GitLabIssueTypeSyncService.class,
                new GitLabIssueTypeSyncService(
                        context.getBean(IssueTypeRepository.class),
                        organizations,
                        clients,
                        context.getBean(GitLabGraphQlResponseHandler.class),
                        context.getBean(GitLabSyncProperties.class),
                        SourceWritesFixture.over(context.getBean(TransactionTemplate.class), IntegrationKind.GITLAB),
                        repositorySources));
    }

    /** The service as Spring proxies it, so its own transaction annotations apply. */
    private <T> T transactional(Class<T> type, T service) {
        TransactionManager manager = transactionManager;
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }
}
