package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.WorkspaceOrganizationMembershipAdapter.MembershipChangedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.dto.GitHubOrganizationEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryAccessRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InterruptedDelivery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class GitHubOrganizationEventHandlerIntegrationTest extends BaseIntegrationTest {

    // The handler reads GitHub's current membership; a plain mock answers for GitHub.
    private final GitHubAccessReader accessReader = mock(GitHubAccessReader.class);
    private final RepositoryAccessRepository readers = mock(RepositoryAccessRepository.class);
    private final GitHubMemberHold memberHold = mock(GitHubMemberHold.class);

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private RepositoryRepository repositories;

    private GitHubOrganizationEventHandler handler;
    private long deliveryWorkspace;
    private SourceGrant readingGrant;

    @Autowired
    private GitHubOrganizationProcessor organizationProcessor;

    @Autowired
    private GitHubUserProcessor userProcessor;

    @Autowired
    private IdentityProviderLookup identityProviders;

    @Autowired
    private WorkspaceOrganizationMembershipAdapter membershipListener;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private ProviderUserRepository userRepository;

    @Autowired
    private OrganizationMembershipRepository membershipRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private TeamMembershipRepository teamMembershipRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PeopleRegistry people;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private GitHubMemberHold connectionHold;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private static final long MEMBER_ID = 231_938_035L;
    private static final long ORGANIZATION_ID = 215_361_191L;

    private Organization testOrganization;
    private IdentityProvider githubProvider;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
        readingGrant = connectionHold.find(deliveryWorkspace).orElseThrow();
        when(memberHold.find(deliveryWorkspace)).thenReturn(Optional.of(readingGrant));
        when(memberHold.hold(any(), any())).thenReturn(true);
        handler = handler(membershipListener);
        when(accessReader.organizationMatches(anyLong(), eq("HephaestusTest"), eq(ORGANIZATION_ID)))
                .thenReturn(true);
        githubReportsMembership("member");
    }

    private GitHubOrganizationEventHandler handler(WorkspaceOrganizationMembershipAdapter listener) {
        return handler(listener, memberHold);
    }

    private GitHubOrganizationEventHandler handler(
            WorkspaceOrganizationMembershipAdapter listener, GitHubMemberHold memberHold) {
        return new GitHubOrganizationEventHandler(
                organizationProcessor,
                userProcessor,
                identityProviders,
                membershipRepository,
                userRepository,
                listener,
                accessReader,
                new GitHubReaderRemovals(readers, repositories, providerLookup, observations),
                memberHold);
    }

    /** GitHub's answer for the fixture member; it also proves the read runs with no transaction open. */
    private void githubReportsMembership(@Nullable String role) {
        when(accessReader.organizationRole(anyLong(), eq("HephaestusTest"), eq(MEMBER_ID)))
                .thenAnswer(read -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return Optional.ofNullable(role);
                });
    }

    private void setupTestData() {
        // Create GitHub provider (required by the handler)
        githubProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create organization
        testOrganization = new Organization();
        testOrganization.setNativeId(ORGANIZATION_ID);
        testOrganization.setLogin("HephaestusTest");
        testOrganization.setCreatedAt(Instant.now());
        testOrganization.setUpdatedAt(Instant.now());
        testOrganization.setName("Hephaestus Test");
        testOrganization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        testOrganization.setHtmlUrl("https://github.com/HephaestusTest");
        testOrganization.setServerId(Objects.requireNonNull(githubProvider.getId()));
        testOrganization = organizationRepository.save(testOrganization);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        deliveryWorkspace = workspaceRepository.save(workspace).getId();
        var connection = new Connection(deliveryWorkspace, IntegrationKind.GITHUB, new GitHubAppConfig(4711L, null));
        connection.setDisplayName(testOrganization.getLogin());
        ConnectionFixtures.confirmRoot(
                connection, new Connection.Root(ORGANIZATION_ID, AccountType.ORG, testOrganization.getLogin(), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        WorkspaceTestFixtures.linkOrganization(workspace, testOrganization.getId());
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("organization.organization");
    }

    @Test
    void shouldKeepMatchingOrganizationIdsSeparateWhenAnotherGitHubInstanceSendsAnUpdate() {
        var other = gitProviderRepository.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://github.organization.example.test"));
        var dto = new GitHubOrganizationEventDTO.GitHubOrganizationDTO(
                testOrganization.getNativeId(),
                "O_123",
                "second",
                "",
                null,
                "https://github.organization.example.test/second",
                null,
                null);
        var created = organizationProcessor.process(dto, required(other.getId()));
        assertNotNull(created);

        var renamed = new GitHubOrganizationEventDTO.GitHubOrganizationDTO(
                dto.id(), dto.nodeId(), "renamed", "", null, null, null, null);
        var updated = organizationProcessor.process(renamed, required(other.getId()));

        assertNotNull(updated);
        assertThat(updated.getId()).isEqualTo(created.getId()).isNotEqualTo(testOrganization.getId());
        assertThat(updated.getLogin()).isEqualTo("renamed");
        assertThat(updated.getHtmlUrl()).isEqualTo(dto.htmlUrl());
        assertThat(organizationRepository
                        .findById(testOrganization.getId())
                        .orElseThrow()
                        .getLogin())
                .isEqualTo("HephaestusTest");
    }

    @Test
    void shouldHandleMemberAddedEvent() throws Exception {
        GitHubOrganizationEventDTO event = loadPayload("organization.member_added");

        handleIn(deliveryWorkspace, handler, event);

        // Then - organization should still exist
        assertThat(organizationRepository.findById(testOrganization.getId())).isPresent();
        // User should be created if membership contains user info
        if (event.membership() != null && event.membership().user() != null) {
            assertThat(userRepository.findByNativeIdAndServerId(
                            required(event.membership().user().id()), githubServerId()))
                    .isPresent();
        }
    }

    @Test
    void shouldHandleMemberRemovedEvent() throws Exception {
        // Given - first add a member
        GitHubOrganizationEventDTO addEvent = loadPayload("organization.member_added");
        if (addEvent.membership() != null && addEvent.membership().user() != null) {
            ProviderUser member = new ProviderUser();
            member.setNativeId(required(addEvent.membership().user().id()));
            member.setServerId(Objects.requireNonNull(githubProvider.getId()));
            member.setLogin(addEvent.membership().user().login());
            member.setAvatarUrl(required(addEvent.membership().user().avatarUrl()));
            member.setCreatedAt(Instant.now());
            member.setUpdatedAt(Instant.now());
            userRepository.save(member);
        }

        // Load remove event
        GitHubOrganizationEventDTO removeEvent = loadPayload("organization.member_removed");

        handleIn(deliveryWorkspace, handler, removeEvent);

        // Then - handler processes without error
        assertThat(organizationRepository.findById(testOrganization.getId())).isPresent();
    }

    @Test
    void shouldStoreAnAddedMemberUnderTheStoredOrganizationAndPerson() throws Exception {
        GitHubOrganizationEventDTO event = loadPayload("organization.member_added");
        long nativeOrganizationId = required(event.organization().id());
        long organizationId = required(testOrganization.getId());
        assertThat(organizationId).as("stored and GitHub ids must differ here").isNotEqualTo(nativeOrganizationId);

        handleIn(deliveryWorkspace, handler, event);

        long nativeUserId =
                required(required(required(event.membership()).user()).id());
        ProviderUser member = userRepository
                .findByNativeIdAndServerId(nativeUserId, githubServerId())
                .orElseThrow();
        assertThat(member.getId()).as("stored and GitHub ids must differ here").isNotEqualTo(nativeUserId);
        assertThat(membershipRepository.findUserIdsByOrganizationId(organizationId))
                .containsExactly(member.getId());
        assertThat(membershipRepository.findUserIdsByOrganizationId(nativeOrganizationId))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreAnAddedMemberOnlyWhileTheConnectionThatReadItHolds(boolean disconnects) throws Exception {
        Workspace workspace = connectedWorkspace();
        when(accessReader.organizationRole(anyLong(), eq("HephaestusTest"), eq(MEMBER_ID)))
                .thenAnswer(read -> {
                    if (disconnects) disconnect(required(workspace.getId()));
                    return Optional.of("member");
                });

        var connected = handler(membershipListener, connectionHold);
        var added = loadPayload("organization.member_added");
        if (disconnects) {
            // The inbox delivers the event again, to the connection of then.
            assertThatThrownBy(() -> handleIn(deliveryWorkspace, connected, added))
                    .isInstanceOf(ConnectionEndedException.class);
        } else {
            handleIn(deliveryWorkspace, connected, added);
        }

        assertThat(membershipRepository.findUserIdsByOrganizationId(required(testOrganization.getId())))
                .hasSize(disconnects ? 0 : 1);
        assertThat(userRepository
                        .findByNativeIdAndServerId(MEMBER_ID, githubServerId())
                        .isPresent())
                .isEqualTo(!disconnects);
    }

    /** The role is lower than the stored one. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheLowerRoleAfterTheResumeWhenTheWorkspaceIsSuspendedMeanwhile(boolean inStep) throws Exception {
        githubReportsMembership("admin");
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));
        Workspace workspace = connectedWorkspace();
        githubReportsMembership("member");
        var delivery = new InterruptedDelivery(context, required(workspace.getId()));
        var suspendingHold = mock(GitHubMemberHold.class, delegatesTo(connectionHold));
        if (inStep) {
            doAnswer(hold -> {
                        delivery.suspend();
                        return connectionHold.hold(hold.getArgument(0), hold.getArgument(1));
                    })
                    .when(suspendingHold)
                    .hold(any(), any());
        } else {
            doAnswer(read -> {
                        delivery.suspend();
                        return connectionHold.find(read.getArgument(0));
                    })
                    .when(suspendingHold)
                    .find(anyLong());
        }
        var suspended = handler(membershipListener, suspendingHold);

        assertThat(delivery.handle(
                        suspended,
                        "github.HephaestusTest.?.organization",
                        new ClassPathResource("integrations/github/organization.member_added.json")
                                .getContentAsByteArray()))
                .isEqualTo("QUEUED");
        assertThat(storedRole()).isEqualTo(OrganizationMemberRole.ADMIN);

        assertThat(delivery.handleAfterTheResume(handler(membershipListener, connectionHold)))
                .isEqualTo("DONE");
        assertThat(storedRole()).isEqualTo(OrganizationMemberRole.MEMBER);
    }

    private OrganizationMemberRole storedRole() {
        long organizationId = required(testOrganization.getId());
        long userId = required(
                membershipRepository.findUserIdsByOrganizationId(organizationId).getFirst());
        return required(membershipRepository
                .findByOrganizationIdAndUserId(organizationId, userId)
                .orElseThrow()
                .getRole());
    }

    private void disconnect(long workspaceId) {
        connectionLifecycle.disconnect(
                connections.findByWorkspaceId(workspaceId).getFirst(),
                Cause.byAccount("DISCONNECT", "ADMIN", null, "late-member", null),
                strategy);
    }

    @Test
    void shouldRemoveAMemberStoredUnderTheStoredOrganizationAndPerson() throws Exception {
        GitHubOrganizationEventDTO addEvent = loadPayload("organization.member_added");
        handleIn(deliveryWorkspace, handler, addEvent);
        long organizationId = required(testOrganization.getId());
        assertThat(membershipRepository.findUserIdsByOrganizationId(organizationId))
                .hasSize(1);
        githubReportsMembership(null);

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_removed"));

        assertThat(membershipRepository.findUserIdsByOrganizationId(organizationId))
                .isEmpty();
    }

    @Test
    void shouldKeepARemovedMemberRemovedWhenTheirOldAdditionIsDeliveredAgain() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));
        githubReportsMembership(null);
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_removed"));

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));

        assertThat(membershipRepository.findUserIdsByOrganizationId(required(testOrganization.getId())))
                .isEmpty();
    }

    /** Another organization has the login, or nobody has it: the answer says nothing about the stored organization. */
    @ParameterizedTest
    @ValueSource(strings = {"", "admin"})
    void shouldLeaveAMemberUnchangedWhenAnAdditionIsAnsweredByAnotherOrganization(String answeredRole)
            throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));
        githubReportsMembership(answeredRole.isEmpty() ? null : answeredRole);
        when(accessReader.organizationMatches(anyLong(), eq("HephaestusTest"), eq(ORGANIZATION_ID)))
                .thenReturn(false);

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));

        long organizationId = required(testOrganization.getId());
        long userId = required(userRepository
                .findByNativeIdAndServerId(MEMBER_ID, githubServerId())
                .orElseThrow()
                .getId());
        assertThat(membershipRepository.findByOrganizationIdAndUserId(organizationId, userId))
                .get()
                .extracting(membership -> membership.getRole())
                .isEqualTo(OrganizationMemberRole.MEMBER);
    }

    @Test
    void shouldApplyARemovalWhenAnotherOrganizationAnswersThatThePersonIsAMember() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));
        when(accessReader.organizationMatches(anyLong(), eq("HephaestusTest"), eq(ORGANIZATION_ID)))
                .thenReturn(false);

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_removed"));

        assertThat(membershipRepository.findUserIdsByOrganizationId(required(testOrganization.getId())))
                .isEmpty();
    }

    @Test
    void shouldStoreTheRoleGitHubReportsRatherThanTheRoleInTheDelivery() throws Exception {
        githubReportsMembership("admin");

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));

        long organizationId = required(testOrganization.getId());
        long userId = required(
                membershipRepository.findUserIdsByOrganizationId(organizationId).getFirst());
        assertThat(membershipRepository.findByOrganizationIdAndUserId(organizationId, userId))
                .get()
                .extracting(membership -> membership.getRole())
                .isEqualTo(OrganizationMemberRole.ADMIN);
    }

    @Test
    void shouldKeepTheMemberWhenTheirOldRemovalIsDeliveredAgain() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_removed"));

        assertThat(membershipRepository.findUserIdsByOrganizationId(required(testOrganization.getId())))
                .hasSize(1);
    }

    @Test
    void shouldRemoveTheMemberWhenGitHubCannotBeReadForARemoval() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));
        Workspace workspace = connectedWorkspace();
        assertThat(currentRoles(workspace)).containsExactly("MEMBER");
        when(accessReader.organizationRole(anyLong(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_removed"));

        assertThat(currentRoles(workspace)).isEmpty();
        assertThat(membershipRepository.findUserIdsByOrganizationId(required(testOrganization.getId())))
                .isEmpty();
    }

    @Test
    void shouldStoreNothingAndFailForARetryWhenGitHubCannotBeReadForAnAddition() throws Exception {
        when(accessReader.organizationRole(anyLong(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("GitHub unavailable"));
        GitHubOrganizationEventDTO added = loadPayload("organization.member_added");

        assertThatThrownBy(() -> handleIn(deliveryWorkspace, handler, added)).isInstanceOf(IllegalStateException.class);

        assertThat(membershipRepository.findUserIdsByOrganizationId(required(testOrganization.getId())))
                .isEmpty();
    }

    @Test
    void shouldApplyARemovalButNoAdditionWhenTheWorkspaceCannotReadGitHub() throws Exception {
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));
        when(memberHold.find(anyLong())).thenReturn(Optional.empty());
        long organizationId = required(testOrganization.getId());

        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_removed"));
        handleIn(deliveryWorkspace, handler, loadPayload("organization.member_added"));

        assertThat(membershipRepository.findUserIdsByOrganizationId(organizationId))
                .isEmpty();
    }

    @Test
    void shouldRemoveAnErasedMembersStoredMembershipAndSignalTheRemovalWhenGitHubStillListsThem() throws Exception {
        GitHubOrganizationEventDTO added = loadPayload("organization.member_added");
        handleIn(deliveryWorkspace, handler, added);
        long organizationId = required(testOrganization.getId());
        long nativeUserId =
                required(required(required(added.membership()).user()).id());
        ProviderUser member = userRepository
                .findByNativeIdAndServerId(nativeUserId, githubServerId())
                .orElseThrow();
        long otherUserId = required(userRepository
                .save(TestUserFactory.createUser(nativeUserId + 1, "other-member", githubProvider))
                .getId());
        membershipRepository.upsertMembership(organizationId, otherUserId, OrganizationMemberRole.MEMBER);
        assertThat(membershipRepository.findUserIdsByOrganizationId(organizationId))
                .containsExactlyInAnyOrder(member.getId(), otherUserId);
        databaseTestUtils.erase(githubServerId(), Long.toString(nativeUserId), null);
        var listener = mock(WorkspaceOrganizationMembershipAdapter.class, delegatesTo(membershipListener));

        // GitHub still lists the erased person; the delivery must neither store nor fail.
        handleIn(deliveryWorkspace, handler(listener), loadPayload("organization.member_added"));

        assertThat(membershipRepository.findUserIdsByOrganizationId(organizationId))
                .as("a targeted delete of the erased person's row only")
                .containsExactly(otherUserId);
        var removal = ArgumentCaptor.forClass(MembershipChangedEvent.class);
        verify(listener).onMemberRemoved(removal.capture());
        assertThat(removal.getValue().userId()).isEqualTo(member.getId());
        assertThat(removal.getValue().organizationId()).isEqualTo(organizationId);
        assertThat(removal.getValue().role()).isNull();
        verify(listener, never()).onMemberAdded(any());
    }

    @Test
    void shouldStoreNoRowForAnErasedPersonWhomTheMirrorNeverHeld() throws Exception {
        GitHubOrganizationEventDTO added = loadPayload("organization.member_added");
        long nativeUserId =
                required(required(required(added.membership()).user()).id());
        databaseTestUtils.erase(githubServerId(), Long.toString(nativeUserId), null);

        handleIn(deliveryWorkspace, handler, added);

        assertThat(userRepository.findByNativeIdAndServerId(nativeUserId, githubServerId()))
                .isEmpty();
        assertThat(membershipRepository.findUserIdsByOrganizationId(required(testOrganization.getId())))
                .isEmpty();
    }

    @Test
    void shouldHandleRenamedEvent() throws Exception {
        GitHubOrganizationEventDTO event = loadPayload("organization.renamed");

        handleIn(deliveryWorkspace, handler, event);

        // Then - organization should reflect new name
        assertThat(organizationRepository.findById(testOrganization.getId()))
                .isPresent()
                .get()
                .satisfies(org -> {
                    // The handler should update the organization login
                    assertThat(org.getLogin()).isEqualTo(event.organization().login());
                });
    }

    @Test
    void shouldDeleteTheTeamsAndTheirMembersWithTheirOrganization() {
        Organization ended = new Organization();
        ended.setNativeId(ORGANIZATION_ID + 1);
        ended.setLogin("ended");
        ended.setHtmlUrl("https://github.com/ended");
        ended.setServerId(githubServerId());
        ended = organizationRepository.save(ended);
        ProviderUser member = userRepository.save(TestUserFactory.createUser(MEMBER_ID, "team-member", githubProvider));
        Team gone = storeTeam(501L, ended);
        Team kept = storeTeam(502L, testOrganization);
        for (Team team : List.of(gone, kept)) {
            teamMembershipRepository.save(new TeamMembership(team, member, TeamMembership.Role.MEMBER));
        }

        organizationProcessor.delete(ended.getNativeId(), githubServerId());

        assertThat(organizationRepository.findAll())
                .extracting(Organization::getId)
                .containsExactly(testOrganization.getId());
        assertThat(teamRepository.findById(gone.getId())).isEmpty();
        assertThat(teamRepository.findById(kept.getId())).isPresent();
        assertThat(teamMembershipRepository.existsByTeam_IdAndUser_Id(gone.getId(), member.getId()))
                .isFalse();
        assertThat(teamMembershipRepository.existsByTeam_IdAndUser_Id(kept.getId(), member.getId()))
                .isTrue();
    }

    @Test
    void shouldStoreAMemberOfATeamOnlyWhileTheWorkspaceIsActive() {
        Workspace workspace = connectedWorkspace();
        ProviderUser person = userRepository.save(TestUserFactory.createUser(MEMBER_ID, "team-member", githubProvider));
        teamMembershipRepository.save(
                new TeamMembership(storeTeam(503L, testOrganization), person, TeamMembership.Role.MEMBER));
        var removed = removalOf(person);

        whileAnotherTransactionSuspends(workspace, () -> membershipListener.onMemberRemoved(removed));
        assertThat(currentRoles(workspace)).isEmpty();
        assertThat(people.findHuman(new PersonIdentity(githubServerId(), Long.toString(MEMBER_ID), null)))
                .as("no account for a person whom the paused workspace does not take")
                .isEmpty();

        lifecycle.resumeWorkspace(workspace.getWorkspaceSlug());
        membershipListener.onMemberRemoved(removed);
        assertThat(currentRoles(workspace)).containsExactly("MEMBER");
    }

    @Test
    void shouldOnlyLowerTheRoleOfACurrentMemberWhileTheWorkspaceIsSuspended() {
        Workspace workspace = connectedWorkspace();
        ProviderUser person = userRepository.save(TestUserFactory.createUser(MEMBER_ID, "member", githubProvider));
        listed(person, OrganizationMemberRole.ADMIN);
        assertThat(currentRoles(workspace)).containsExactly("ADMIN");
        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        jdbc.update("UPDATE membership SET role_source = 'PERSON' WHERE workspace_id = ?", workspace.getId());
        listed(person, OrganizationMemberRole.MEMBER);
        assertThat(currentRoles(workspace)).as("a role that a person set").containsExactly("ADMIN");

        jdbc.update("UPDATE membership SET role_source = 'PROVIDER' WHERE workspace_id = ?", workspace.getId());
        listed(person, OrganizationMemberRole.MEMBER);
        assertThat(currentRoles(workspace)).containsExactly("MEMBER");

        listed(person, OrganizationMemberRole.ADMIN);
        assertThat(currentRoles(workspace)).as("a higher role").containsExactly("MEMBER");

        // The former member below was an admin, so the provider's role is lower than the one that the row keeps.
        jdbc.update("UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ?", workspace.getId());
        membershipRepository.deleteByOrganizationIdAndUserIdIn(
                required(testOrganization.getId()), List.of(required(person.getId())));
        membershipListener.onMemberRemoved(removalOf(person));
        assertThat(currentRoles(workspace)).as("a removal").isEmpty();

        listed(person, OrganizationMemberRole.MEMBER);
        assertThat(currentRoles(workspace)).as("a former admin").isEmpty();
    }

    /** GitHub lists the person with this role, and the workspace hears of the change. */
    private void listed(ProviderUser person, OrganizationMemberRole role) {
        membershipRepository.upsertMembership(required(testOrganization.getId()), required(person.getId()), role);
        membershipListener.onMemberAdded(new MembershipChangedEvent(
                readingGrant.connection(),
                required(testOrganization.getId()),
                testOrganization.getLogin(),
                required(person.getId()),
                person.getLogin(),
                role.name()));
    }

    private Workspace connectedWorkspace() {
        return workspaceRepository.findById(deliveryWorkspace).orElseThrow();
    }

    private MembershipChangedEvent removalOf(ProviderUser person) {
        return new MembershipChangedEvent(
                readingGrant.connection(),
                required(testOrganization.getId()),
                testOrganization.getLogin(),
                required(person.getId()),
                person.getLogin(),
                null);
    }

    /** The transaction of {@code change} has read the workspace when another one suspends it. */
    private void whileAnotherTransactionSuspends(Workspace workspace, Runnable change) {
        transactions.executeWithoutResult(status -> {
            assertThat(workspaceRepository.findById(required(workspace.getId())))
                    .isPresent();
            CompletableFuture.runAsync(
                            OrganizationJobs.capture(() -> lifecycle.suspendWorkspace(workspace.getWorkspaceSlug())))
                    .join();
            change.run();
        });
    }

    private List<@Nullable String> currentRoles(Workspace workspace) {
        return jdbc.queryForList(
                "SELECT role FROM membership WHERE workspace_id = ? AND left_at IS NULL",
                String.class,
                workspace.getId());
    }

    private Team storeTeam(long nativeId, Organization organization) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setServerId(githubServerId());
        team.setOrganization(organization);
        team.setName("Backend");
        team.setSlug("backend");
        team.setHtmlUrl(organization.getHtmlUrl() + "/teams/backend");
        return teamRepository.save(team);
    }

    private GitHubOrganizationEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubOrganizationEventDTO.class);
    }

    private Long githubServerId() {
        Long id = githubProvider.getId();
        assertNotNull(id);
        return id;
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
