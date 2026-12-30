package de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse.GitLabAccessLevel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse.GitLabMemberUser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

class GitLabGroupMemberSyncServiceTest extends BaseUnitTest {

    private static final Long TEST_PROVIDER_ID = 100L;
    private static final Long SCOPE_ID = 1L;
    private static final String GROUP_PATH = "my-org";
    private static final long GROUP_ID = 7L;
    private static final GitLabPageInfo LAST_PAGE = new GitLabPageInfo(false, null);

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private OrganizationMembershipRepository organizationMembershipRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ErasedScmPeople erased;

    @Mock
    private GitLabOrganizationLinkService organizationLinkService;

    @Mock
    private RepositorySources repositorySources;

    @Mock
    private WorkspaceOrganizationMembershipAdapter organizationMembershipListener;

    private final GitLabSyncProperties gitLabProperties = new GitLabSyncProperties(
            Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(10)); // fast throttle for tests

    private GitLabGroupMemberSyncService service;
    private Organization testOrg;

    @BeforeEach
    void setUp() {
        IdentityProvider gitLabProvider = TestEntities.gitProvider(TEST_PROVIDER_ID, IdentityProviderType.GITLAB);

        // TransactionTemplate that executes callbacks directly (no real transactions needed)
        PlatformTransactionManager mockTxManager = mock(PlatformTransactionManager.class);
        lenient().when(mockTxManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        TransactionTemplate txTemplate = new TransactionTemplate(mockTxManager);

        // Default: advisory lock always succeeds
        lenient()
                .when(userRepository.tryAcquireLoginLock(anyString(), anyLong()))
                .thenReturn(true);

        // Default: responseHandler.handle() returns CONTINUE (valid response)
        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        // Default: every page says what it lists and whether more follows (proven against real GraphQL in
        // GitLabInheritedMembershipIntegrationTest).
        lenient().when(responseHandler.isWholePage(any(), anyString())).thenReturn(true);
        // Default: this scope's reading of the group is authoritative for it.
        lenient().when(organizationLinkService.mayWriteGroup(anyLong(), any())).thenReturn(true);
        lenient().when(organizationLinkService.connectedGroupId(anyLong())).thenReturn(Optional.of(GROUP_ID));
        // Default: the database stores each membership row; it refuses only an erased person's.
        lenient()
                .when(organizationMembershipRepository.upsertMembership(
                        anyLong(), anyLong(), any(), any(OrganizationMembershipRepository.Grant.class)))
                .thenReturn(1);

        service = new GitLabGroupMemberSyncService(
                graphQlClientProvider,
                responseHandler,
                organizationRepository,
                organizationMembershipRepository,
                userRepository,
                erased,
                organizationLinkService,
                repositorySources,
                gitLabProperties,
                organizationMembershipListener,
                SourceWritesFixture.over(txTemplate, IntegrationKind.GITLAB));

        testOrg = new Organization();
        testOrg.setId(42L);
        testOrg.setNativeId(GROUP_ID);
        testOrg.setLogin("my-org");
        testOrg.setProviderId(Objects.requireNonNull(gitLabProvider.getId()));
    }

    /**
     * Helper to set up a user that can be found after upsert.
     * Registers findByNativeIdAndProviderId to return a user with the given nativeId.
     */
    private void stubUserLookup(long nativeId, long userId) {
        User user = new User();
        user.setId(userId);
        user.setNativeId(nativeId);
        user.setType(User.Type.USER);
        when(userRepository.findByNativeIdAndProviderId(nativeId, TEST_PROVIDER_ID))
                .thenReturn(Optional.of(user));
    }

    @Nested
    class ArgumentValidation {

        @Test
        void nullOrganization_returnsNegative() {
            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, null);
            assertThat(result).isEqualTo(-1);
            verifyNoInteractions(graphQlClientProvider);
        }

        @Test
        void nullGroupPath_returnsNegative() {
            int result = service.syncGroupMemberships(SCOPE_ID, null, testOrg);
            assertThat(result).isEqualTo(-1);
            verifyNoInteractions(graphQlClientProvider);
        }

        @Test
        void blankGroupPath_returnsNegative() {
            int result = service.syncGroupMemberships(SCOPE_ID, "   ", testOrg);
            assertThat(result).isEqualTo(-1);
            verifyNoInteractions(graphQlClientProvider);
        }
    }

    @Nested
    class ConnectedOrganization {

        @Test
        void shouldResolveTheGroupOnTheConnectedInstanceWhenTheScopeHasAConnection() {
            when(repositorySources.providerId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                    .thenReturn(Optional.of(TEST_PROVIDER_ID));
            when(organizationRepository.findByLoginIgnoreCaseAndProviderId(GROUP_PATH, TEST_PROVIDER_ID))
                    .thenReturn(Optional.of(testOrg));

            assertThat(service.connectedOrganization(SCOPE_ID, GROUP_PATH)).contains(testOrg);
        }

        @Test
        void shouldResolveNothingWhenTheScopeHasNoConnectedInstance() {
            when(repositorySources.providerId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                    .thenReturn(Optional.empty());

            assertThat(service.connectedOrganization(SCOPE_ID, GROUP_PATH)).isEmpty();
            verifyNoInteractions(organizationRepository);
        }

        @Test
        void shouldResolveNothingWhenTheGroupWasNotSyncedFromTheConnectedInstance() {
            when(repositorySources.providerId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                    .thenReturn(Optional.of(TEST_PROVIDER_ID));
            when(organizationRepository.findByLoginIgnoreCaseAndProviderId(GROUP_PATH, TEST_PROVIDER_ID))
                    .thenReturn(Optional.empty());

            assertThat(service.connectedOrganization(SCOPE_ID, GROUP_PATH)).isEmpty();
        }
    }

    @Nested
    class ProviderResolution {

        @Test
        void groupThisScopeMayNotWrite_syncsNothing() {
            when(organizationLinkService.mayWriteGroup(SCOPE_ID, testOrg)).thenReturn(false);

            assertThat(service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg))
                    .isEqualTo(-1);
            verifyNoInteractions(graphQlClientProvider, organizationMembershipRepository);
        }
    }

    @Nested
    class ConnectedGroup {

        @Test
        void shouldAskNothingWhenTheOrganizationIsNotTheConnectedGroup() {
            testOrg.setNativeId(GROUP_ID + 1);

            assertThat(service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg))
                    .isEqualTo(-1);
            verifyNoInteractions(graphQlClientProvider, organizationMembershipRepository);
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = "gid://gitlab/Group/8")
        void shouldChangeNoMembershipWhenAnotherOrNoGroupAnswersForAPage(@Nullable String answeredId) {
            var page1 = mockMembersPage(
                    List.of(createMember("gid://gitlab/User/10", "alice", "Alice", 30)),
                    new GitLabPageInfo(true, "cursor1"));
            var page2 = mockMembersPage(List.of(createMember("gid://gitlab/User/20", "bob", "Bob", 50)), LAST_PAGE);
            answerFor(page2, answeredId);
            mockSequentialExecute(mockClient(), page1, page2);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            assertThat(service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg))
                    .isEqualTo(-1);

            verifyNoInteractions(userRepository, organizationMembershipRepository, organizationMembershipListener);
        }
    }

    @Nested
    class SinglePage {

        @Test
        void syncsAllMembers() throws InterruptedException {
            var member1 = createMember("gid://gitlab/User/10", "alice", "Alice", 30); // DEVELOPER → MEMBER
            var member2 = createMember("gid://gitlab/User/20", "bob", "Bob", 50); // OWNER → ADMIN

            ClientGraphQlResponse response = mockMembersPage(List.of(member1, member2), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            stubUserLookup(10L, 1010L);
            stubUserLookup(20L, 1020L);
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of());

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(2);

            verify(organizationMembershipRepository)
                    .upsertMembership(
                            42L,
                            1010L,
                            OrganizationMemberRole.MEMBER,
                            new OrganizationMembershipRepository.Grant("DEVELOPER", null, null, null));
            verify(organizationMembershipRepository)
                    .upsertMembership(
                            42L,
                            1020L,
                            OrganizationMemberRole.ADMIN,
                            new OrganizationMembershipRepository.Grant("OWNER", null, null, null));

            verify(userRepository, times(2))
                    .upsertUser(
                            anyLong(),
                            eq(TEST_PROVIDER_ID),
                            anyString(),
                            any(),
                            anyString(),
                            anyString(),
                            isNull(),
                            anyString(),
                            any(),
                            any(),
                            any());
            verify(userRepository, never()).save(any(User.class));

            verify(userRepository).freeLoginConflicts("alice", 10L, TEST_PROVIDER_ID);
            verify(userRepository).freeLoginConflicts("bob", 20L, TEST_PROVIDER_ID);

            verify(graphQlClientProvider, times(4)).waitIfRateLimitLow(SCOPE_ID);

            ArgumentCaptor<OrganizationSyncedEvent> eventCaptor =
                    ArgumentCaptor.forClass(OrganizationSyncedEvent.class);
            verify(organizationMembershipListener).onOrganizationMembershipsSynced(eventCaptor.capture());
            assertThat(eventCaptor.getValue().organizationId()).isEqualTo(42L);
            assertThat(eventCaptor.getValue().organizationLogin()).isEqualTo("my-org");
        }

        @Test
        void duplicateMember_countedOnce() {
            var member1 = createMember("gid://gitlab/User/10", "alice", "Alice", 30);
            var member2 = createMember("gid://gitlab/User/10", "alice", "Alice", 30); // duplicate

            ClientGraphQlResponse response = mockMembersPage(List.of(member1, member2), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            stubUserLookup(10L, 1010L);
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of());

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            // Returns unique count, not total appearances
            assertThat(result).isEqualTo(1);
        }

        @Test
        void userListedThroughTwoGrants_keepsTheHigherRole() {
            var invitedGroupMaintainer = createMember("gid://gitlab/User/10", "alice", "Alice", 40);
            var directDeveloper = createMember("gid://gitlab/User/10", "alice", "Alice", 30);

            ClientGraphQlResponse response =
                    mockMembersPage(List.of(invitedGroupMaintainer, directDeveloper), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
            stubUserLookup(10L, 1010L);
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of());

            service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            verify(organizationMembershipRepository)
                    .upsertMembership(
                            42L,
                            1010L,
                            OrganizationMemberRole.ADMIN,
                            new OrganizationMembershipRepository.Grant("MAINTAINER", null, null, null));
            verify(organizationMembershipRepository, never())
                    .upsertMembership(
                            42L,
                            1010L,
                            OrganizationMemberRole.MEMBER,
                            new OrganizationMembershipRepository.Grant("DEVELOPER", null, null, null));
        }

        @Test
        void listsTheGroupsDirectInheritedAndInvitedGroupsMembers() {
            HttpGraphQlClient client = mockClient();
            GraphQlClient.RequestSpec request = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(request);
            when(request.variable(anyString(), any())).thenReturn(request);
            ClientGraphQlResponse page = mockMembersPage(List.of(), LAST_PAGE);
            when(request.execute()).thenReturn(Mono.just(page));

            service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            verify(request).variable("relations", List.of("DIRECT", "INHERITED", "SHARED_FROM_GROUPS"));
        }
    }

    @Nested
    class MultiPage {

        @Test
        void fetchesAllPages() throws InterruptedException {
            var member1 = createMember("gid://gitlab/User/10", "alice", "Alice", 30);
            var member2 = createMember("gid://gitlab/User/20", "bob", "Bob", 40);

            ClientGraphQlResponse page1 = mockMembersPage(List.of(member1), new GitLabPageInfo(true, "cursor1"));
            ClientGraphQlResponse page2 = mockMembersPage(List.of(member2), new GitLabPageInfo(false, null));

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, page1, page2);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            stubUserLookup(10L, 1010L);
            stubUserLookup(20L, 1020L);
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of());

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(2);

            verify(graphQlClientProvider, times(5)).waitIfRateLimitLow(SCOPE_ID);
        }

        @Test
        void nullCursor_stopsPagination() {
            var member = createMember("gid://gitlab/User/10", "alice", "Alice", 30);
            // hasNextPage=true but endCursor=null
            ClientGraphQlResponse response = mockMembersPage(List.of(member), new GitLabPageInfo(true, null));

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            // Sync incomplete → event NOT fired, stale removal skipped
            assertThat(result).isEqualTo(-1);
            verify(organizationMembershipListener, never()).onOrganizationMembershipsSynced(any());
            verify(organizationMembershipRepository, never()).deleteByOrganizationIdAndUserIdIn(anyLong(), any());
        }
    }

    @Nested
    class StaleMemberRemoval {

        @Test
        void removesStaleMembers() {
            var member = createMember("gid://gitlab/User/10", "alice", "Alice", 30);

            ClientGraphQlResponse response = mockMembersPage(List.of(member), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            stubUserLookup(10L, 1010L);

            // Existing memberships include a stale user (id=9999)
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of(1010L, 9999L));

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(1);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Collection<Long>> staleCaptor = ArgumentCaptor.forClass(Collection.class);
            verify(organizationMembershipRepository).deleteByOrganizationIdAndUserIdIn(eq(42L), staleCaptor.capture());
            assertThat(staleCaptor.getValue()).containsExactly(9999L);
        }

        @Test
        void staleRemovalSkipped_whenIncomplete() {
            HttpGraphQlClient client = mockClient();
            ClientGraphQlResponse invalidResp = mock(ClientGraphQlResponse.class);
            lenient().when(invalidResp.isValid()).thenReturn(false);
            lenient().when(invalidResp.getErrors()).thenReturn(List.of());

            // Invalid response → handler returns ABORT
            when(responseHandler.handle(eq(invalidResp), anyString(), any()))
                    .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));

            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(invalidResp));
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(-1);
            verify(organizationMembershipRepository, never()).deleteByOrganizationIdAndUserIdIn(anyLong(), any());
            // Event NOT fired on incomplete sync
            verify(organizationMembershipListener, never()).onOrganizationMembershipsSynced(any());
        }
    }

    @Nested
    class ErrorHandling {

        /** GraphQL lists an e-mail invitation nobody has accepted with no user; it grants nobody access. */
        @Test
        void pendingInvitation_isSkippedAndTheRosterStaysComplete() {
            var pendingInvitation =
                    new GitLabGroupMemberResponse(null, new GitLabAccessLevel("DEVELOPER", 30), null, null);
            var validMember = createMember("gid://gitlab/User/10", "alice", "Alice", 30);

            ClientGraphQlResponse response = mockMembersPage(List.of(pendingInvitation, validMember), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
            stubUserLookup(10L, 1010L);
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of(1010L, 1030L));

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(1);
            verify(organizationMembershipRepository)
                    .upsertMembership(
                            42L,
                            1010L,
                            OrganizationMemberRole.MEMBER,
                            new OrganizationMembershipRepository.Grant("DEVELOPER", null, null, null));
            verify(organizationMembershipRepository).deleteByOrganizationIdAndUserIdIn(42L, Set.of(1030L));
            verify(organizationMembershipListener).onOrganizationMembershipsSynced(any());
        }

        @Test
        void invalidGid_leavesTheRosterIncomplete() {
            var badMember = createMember("invalid-gid", "baduser", "Bad User", 30);
            var goodMember = createMember("gid://gitlab/User/10", "alice", "Alice", 30);

            ClientGraphQlResponse response = mockMembersPage(List.of(badMember, goodMember), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(-1);
            verify(organizationMembershipRepository, never()).deleteByOrganizationIdAndUserIdIn(anyLong(), any());
            verify(organizationMembershipListener, never()).onOrganizationMembershipsSynced(any());
            // Nothing is written from an incomplete listing, not even the readable member.
            verify(organizationMembershipRepository, never())
                    .upsertMembership(anyLong(), anyLong(), any(), any(OrganizationMembershipRepository.Grant.class));
            verify(userRepository, never())
                    .upsertUser(
                            anyLong(),
                            anyLong(),
                            anyString(),
                            any(),
                            anyString(),
                            anyString(),
                            anyString(),
                            anyString(),
                            any(),
                            any(),
                            any());
        }

        @Test
        void interruptedDuringSleep_returnsNegative() {
            var member = createMember("gid://gitlab/User/10", "alice", "Alice", 30);

            // First page has more pages; second page will trigger Thread.sleep which throws
            ClientGraphQlResponse page1 = mockMembersPage(List.of(member), new GitLabPageInfo(true, "cursor1"));

            HttpGraphQlClient client = mockClient();
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(page1));
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            // Interrupt the current thread before the sleep
            Thread.currentThread().interrupt();

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(-1);
            // Clear interrupted flag for other tests
            Thread.interrupted();
        }

        @Test
        void interruptedDuringRateLimitWait_breaksLoop() throws InterruptedException {
            doThrow(new InterruptedException("rate limit wait interrupted"))
                    .when(graphQlClientProvider)
                    .waitIfRateLimitLow(SCOPE_ID);

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            // Incomplete sync → -1, no event
            assertThat(result).isEqualTo(-1);
            verify(organizationMembershipListener, never()).onOrganizationMembershipsSynced(any());
            // Clear interrupted flag
            Thread.interrupted();
        }

        @Test
        void graphQlException_returnsNegative() {
            HttpGraphQlClient client = mockClient();
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.error(new RuntimeException("network error")));
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(-1);
        }

        @Test
        void emptyMemberList_doesNotDeleteAll() {
            ClientGraphQlResponse response = mockMembersPage(List.of(), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            // Existing memberships
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of(1010L, 1020L));

            int result = service.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            // Zero members synced
            assertThat(result).isEqualTo(0);

            // All existing memberships are stale — they get removed
            // (this is correct behavior: the group is now empty)
            @SuppressWarnings("unchecked")
            ArgumentCaptor<Collection<Long>> staleCaptor = ArgumentCaptor.forClass(Collection.class);
            verify(organizationMembershipRepository).deleteByOrganizationIdAndUserIdIn(eq(42L), staleCaptor.capture());
            assertThat(staleCaptor.getValue()).containsExactlyInAnyOrder(1010L, 1020L);
        }
    }

    @Nested
    @DisplayName("syncGroupMemberships — listener")
    class ListenerTests {

        @Test
        void noListener_doesNotThrow() {
            PlatformTransactionManager mockTxManager = mock(PlatformTransactionManager.class);
            lenient().when(mockTxManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            TransactionTemplate txTemplate = new TransactionTemplate(mockTxManager);

            var serviceNoListener = new GitLabGroupMemberSyncService(
                    graphQlClientProvider,
                    responseHandler,
                    organizationRepository,
                    organizationMembershipRepository,
                    userRepository,
                    erased,
                    organizationLinkService,
                    repositorySources,
                    gitLabProperties,
                    null,
                    SourceWritesFixture.over(txTemplate, IntegrationKind.GITLAB));

            var member = createMember("gid://gitlab/User/10", "alice", "Alice", 30);
            ClientGraphQlResponse response = mockMembersPage(List.of(member), LAST_PAGE);
            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, response);
            when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);

            stubUserLookup(10L, 1010L);
            when(organizationMembershipRepository.findUserIdsByOrganizationId(42L))
                    .thenReturn(List.of());

            int result = serviceNoListener.syncGroupMemberships(SCOPE_ID, GROUP_PATH, testOrg);

            assertThat(result).isEqualTo(1);
        }
    }

    @Nested
    class UpsertUser {

        @Test
        void upsertsViaNativeSql() {
            stubUserLookup(42L, 1042L);

            var memberUser = new GitLabMemberUser(
                    "gid://gitlab/User/42",
                    "alice",
                    "Alice A.",
                    "https://gitlab.com/avatar.png",
                    "https://gitlab.com/alice",
                    true);

            Long userId = service.upsertUser(memberUser, TEST_PROVIDER_ID);

            assertThat(userId).isEqualTo(1042L);

            verify(userRepository).tryAcquireLoginLock("alice", TEST_PROVIDER_ID);

            verify(userRepository).freeLoginConflicts("alice", 42L, TEST_PROVIDER_ID);

            verify(userRepository)
                    .upsertUser(
                            42L,
                            TEST_PROVIDER_ID,
                            "alice",
                            "Alice A.",
                            "https://gitlab.com/avatar.png",
                            "https://gitlab.com/alice",
                            "BOT",
                            "BOT",
                            null,
                            null,
                            null);
            verify(userRepository, never()).save(any(User.class));
        }

        @Test
        void lockNotAcquired_proceedsWithoutFreeConflicts() {
            when(userRepository.tryAcquireLoginLock("alice", TEST_PROVIDER_ID)).thenReturn(false);
            stubUserLookup(42L, 1042L);

            var memberUser = new GitLabMemberUser(
                    "gid://gitlab/User/42", "alice", "Alice", null, "https://gitlab.com/alice", null);

            Long userId = service.upsertUser(memberUser, TEST_PROVIDER_ID);

            assertThat(userId).isEqualTo(1042L);
            verify(userRepository, never()).freeLoginConflicts(anyString(), anyLong(), anyLong());
            verify(userRepository)
                    .upsertUser(
                            eq(42L),
                            eq(TEST_PROVIDER_ID),
                            eq("alice"),
                            eq("Alice"),
                            eq(""),
                            eq("https://gitlab.com/alice"),
                            isNull(),
                            eq("USER"),
                            any(),
                            any(),
                            any());
        }

        @Test
        void nullAvatarUrl_defaultsToEmpty() {
            stubUserLookup(42L, 1042L);

            var memberUser =
                    new GitLabMemberUser("gid://gitlab/User/42", "alice", null, null, "https://gitlab.com/alice", null);

            Long userId = service.upsertUser(memberUser, TEST_PROVIDER_ID);

            assertThat(userId).isEqualTo(1042L);
            verify(userRepository)
                    .upsertUser(
                            eq(42L),
                            eq(TEST_PROVIDER_ID),
                            eq("alice"),
                            any(),
                            eq(""),
                            eq("https://gitlab.com/alice"),
                            isNull(),
                            eq("USER"),
                            any(),
                            any(),
                            any());
        }

        @Test
        void invalidGid_returnsNull() {
            var memberUser =
                    new GitLabMemberUser("not-a-valid-gid", "alice", "Alice", null, "https://gitlab.com/alice", null);

            Long userId = service.upsertUser(memberUser, TEST_PROVIDER_ID);

            assertThat(userId).isNull();
            verify(userRepository, never())
                    .upsertUser(
                            anyLong(),
                            anyLong(),
                            anyString(),
                            any(),
                            anyString(),
                            anyString(),
                            anyString(),
                            anyString(),
                            any(),
                            any(),
                            any());
        }

        @Test
        void userNotFoundAfterUpsert_returnsNull() {
            when(userRepository.findByNativeIdAndProviderId(42L, TEST_PROVIDER_ID))
                    .thenReturn(Optional.empty());

            var memberUser = new GitLabMemberUser(
                    "gid://gitlab/User/42", "alice", "Alice", null, "https://gitlab.com/alice", null);

            Long userId = service.upsertUser(memberUser, TEST_PROVIDER_ID);

            assertThat(userId).isNull();
            // Upsert was still attempted
            verify(userRepository)
                    .upsertUser(
                            eq(42L),
                            eq(TEST_PROVIDER_ID),
                            anyString(),
                            any(),
                            anyString(),
                            anyString(),
                            isNull(),
                            anyString(),
                            any(),
                            any(),
                            any());
        }
    }

    @Nested
    class MapAccessLevel {

        @Test
        void owner_mapsToAdmin() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("OWNER", 50)))
                    .isEqualTo(OrganizationMemberRole.ADMIN);
        }

        @Test
        void maintainer_mapsToAdmin() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("MAINTAINER", 40)))
                    .isEqualTo(OrganizationMemberRole.ADMIN);
        }

        @Test
        void developer_mapsToMember() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("DEVELOPER", 30)))
                    .isEqualTo(OrganizationMemberRole.MEMBER);
        }

        @Test
        void reporter_mapsToMember() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("REPORTER", 20)))
                    .isEqualTo(OrganizationMemberRole.MEMBER);
        }

        @Test
        void planner_mapsToMember() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("PLANNER", 15)))
                    .isEqualTo(OrganizationMemberRole.MEMBER);
        }

        @Test
        void guest_mapsToMember() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("GUEST", 10)))
                    .isEqualTo(OrganizationMemberRole.MEMBER);
        }

        @Test
        void minimalAccess_mapsToMember() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("MINIMAL_ACCESS", 5)))
                    .isEqualTo(OrganizationMemberRole.MEMBER);
        }

        @Test
        void nullAccessLevel_mapsToMember() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(null)).isEqualTo(OrganizationMemberRole.MEMBER);
        }

        @Test
        void nullIntegerValue_mapsToMember() {
            assertThat(GitLabGroupMemberSyncService.mapAccessLevel(new GitLabAccessLevel("UNKNOWN", null)))
                    .isEqualTo(OrganizationMemberRole.MEMBER);
        }
    }

    private GitLabGroupMemberResponse createMember(String gid, String username, String name, int accessLevel) {
        return new GitLabGroupMemberResponse(
                new GitLabMemberUser(gid, username, name, null, "https://gitlab.com/" + username, null),
                new GitLabAccessLevel(accessLevelName(accessLevel), accessLevel),
                null,
                null);
    }

    private static String accessLevelName(int level) {
        return switch (level) {
            case 5 -> "MINIMAL_ACCESS";
            case 10 -> "GUEST";
            case 15 -> "PLANNER";
            case 20 -> "REPORTER";
            case 30 -> "DEVELOPER";
            case 40 -> "MAINTAINER";
            case 50 -> "OWNER";
            default -> "UNKNOWN";
        };
    }

    private HttpGraphQlClient mockClient() {
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        when(graphQlClientProvider.forScope(any(), any())).thenReturn(client);
        return client;
    }

    @SuppressWarnings("unchecked")
    private ClientGraphQlResponse mockMembersPage(
            List<GitLabGroupMemberResponse> members, @Nullable GitLabPageInfo pageInfo) {
        ClientGraphQlResponse resp = mock(ClientGraphQlResponse.class);
        lenient().when(resp.isValid()).thenReturn(true);
        answerFor(resp, "gid://gitlab/Group/" + GROUP_ID);

        ClientResponseField nodesField = mock(ClientResponseField.class);
        lenient()
                .when(nodesField.<GitLabGroupMemberResponse>toEntityList(any(Class.class)))
                .thenReturn(members);
        lenient().when(resp.field("group.groupMembers.nodes")).thenReturn(nodesField);

        ClientResponseField pageInfoField = mock(ClientResponseField.class);
        lenient().when(pageInfoField.<GitLabPageInfo>toEntity(any(Class.class))).thenReturn(pageInfo);
        lenient().when(resp.field("group.groupMembers.pageInfo")).thenReturn(pageInfoField);

        return resp;
    }

    private static void answerFor(ClientGraphQlResponse response, @Nullable String groupId) {
        ClientResponseField idField = mock(ClientResponseField.class);
        lenient().when(idField.<String>getValue()).thenReturn(groupId);
        lenient().when(response.field("group.id")).thenReturn(idField);
    }

    private void mockSequentialExecute(
            HttpGraphQlClient client, ClientGraphQlResponse first, ClientGraphQlResponse... rest) {
        GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName(anyString())).thenReturn(requestSpec);
        when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);

        var responses = when(requestSpec.execute()).thenReturn(Mono.just(first));

        for (ClientGraphQlResponse response : rest) {

            responses = responses.thenReturn(Mono.just(response));
        }
    }
}
