package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueWriter;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.WorkActors;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class GitLabIssueProcessorTest extends BaseUnitTest {

    private static final long REPO_ID = 1L;
    private static final long RAW_ISSUE_ID = 422296L;
    private static final long ENTITY_ISSUE_ID = 100L;
    private static final int ISSUE_IID = 5;
    private static final long RAW_USER_ID = 90001L;
    private static final long ENTITY_USER_ID = 200L;
    private static final Long PROVIDER_ID = 2L;

    @Mock
    private WorkActors actors;

    @Mock
    private GitLabUserService gitLabUserService;

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private LabelRepository labelRepository;

    @Mock
    private MilestoneRepository milestoneRepository;

    @Mock
    private IssueTypeRepository issueTypeRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private GitLabIssueProcessor processor;
    private Repository testRepo;
    private IdentityProvider gitLabProvider;

    @BeforeEach
    void setUp() {
        var identityProviders = mock(IdentityProviderLookup.class);
        lenient()
                .when(identityProviders.findById(PROVIDER_ID))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        PROVIDER_ID, IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));
        processor = new GitLabIssueProcessor(
                gitLabUserService,
                issueRepository,
                new IssueWriter(issueRepository),
                new GitLabMilestoneProcessor(
                        gitLabUserService,
                        userRepository,
                        labelRepository,
                        identityProviders,
                        milestoneRepository,
                        issueRepository,
                        eventPublisher),
                issueTypeRepository,
                userRepository,
                labelRepository,
                eventPublisher,
                new GitLabItemIdentity(new SimpleMeterRegistry()),
                mock(DeletedItems.class),
                actors);

        gitLabProvider = new IdentityProvider();
        gitLabProvider.setId(PROVIDER_ID);
        gitLabProvider.setType(IdentityProviderType.GITLAB);
        gitLabProvider.setServerUrl("https://gitlab.lrz.de");

        testRepo = new Repository();
        testRepo.setId(REPO_ID);
        testRepo.setNameWithOwner("hephaestustest/demo-repository");
        testRepo.setProviderId(Objects.requireNonNull(gitLabProvider.getId()));

        // Default: upsertCore succeeds
        lenient()
                .when(issueRepository.upsertCore(
                        anyLong(),
                        anyLong(),
                        anyInt(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        anyLong(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        anyBoolean(),
                        any()))
                .thenReturn(1);

        // upsertUser is void — no stubbing needed
    }

    @Nested
    class ConfidentialFiltering {

        @Test
        void processSkipsConfidential() {
            GitLabIssueEventDTO event = createEvent("open", "opened", true);
            ProcessingContext ctx = createContext();

            Issue result = processor.process(event, ctx);

            assertThat(result).isNull();
            verify(issueRepository, never())
                    .upsertCore(
                            anyLong(),
                            anyLong(),
                            anyInt(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyLong(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void purgeConfidentialTombstonesStoredSnapshot() {
            GitLabIssueEventDTO event = createEvent("update", "opened", true);
            when(issueRepository.tombstoneConfidentialIssue(
                            eq(REPO_ID), eq(ISSUE_IID), eq(PROVIDER_ID), eq(RAW_ISSUE_ID), any(), any()))
                    .thenReturn(1);

            boolean purged = processor.purgeConfidential(event, createContext());

            assertThat(purged).isTrue();
            verify(issueRepository)
                    .tombstoneConfidentialIssue(
                            eq(REPO_ID), eq(ISSUE_IID), eq(PROVIDER_ID), eq(RAW_ISSUE_ID), any(), any());
        }

        @Test
        void purgeConfidentialIsNoopWhenNothingStored() {
            GitLabIssueEventDTO event = createEvent("update", "opened", true);
            when(issueRepository.tombstoneConfidentialIssue(
                            eq(REPO_ID), eq(ISSUE_IID), eq(PROVIDER_ID), eq(RAW_ISSUE_ID), any(), any()))
                    .thenReturn(0);

            boolean purged = processor.purgeConfidential(event, createContext());

            assertThat(purged).isFalse();
        }

        @Test
        void shouldTombstoneNothingWhenTheConfidentialHookNamesNoIssueId() {
            GitLabIssueEventDTO confidential = createEvent("update", "opened", true);
            var attrs = Objects.requireNonNull(confidential.objectAttributes());
            GitLabIssueEventDTO withoutId = new GitLabIssueEventDTO(
                    confidential.objectKind(),
                    confidential.eventType(),
                    confidential.user(),
                    confidential.project(),
                    new GitLabIssueEventDTO.ObjectAttributes(
                            null,
                            attrs.iid(),
                            attrs.title(),
                            attrs.description(),
                            attrs.state(),
                            attrs.action(),
                            attrs.confidential(),
                            attrs.authorId(),
                            attrs.assigneeId(),
                            attrs.milestoneId(),
                            attrs.createdAt(),
                            attrs.updatedAt(),
                            attrs.closedAt(),
                            attrs.duplicatedToId(),
                            attrs.type(),
                            attrs.url()),
                    confidential.labels(),
                    confidential.assignees(),
                    confidential.changes());

            assertThat(processor.purgeConfidential(withoutId, createContext())).isFalse();

            verifyNoInteractions(issueRepository);
        }

        @Test
        void processFromSyncHidesConfidentialEvenWithoutAVersion() {
            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    "desc",
                    "opened",
                    true,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);
            var result = processor.processFromSync(
                    syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);
            verify(issueRepository)
                    .tombstoneConfidentialIssue(eq(REPO_ID), eq(5), eq(PROVIDER_ID), eq(422296L), isNull(), any());
            verify(issueRepository, never())
                    .upsertCore(
                            anyLong(),
                            anyLong(),
                            anyInt(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyLong(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }
    }

    @Nested
    class StateMapping {

        @Test
        void openedMapsToOpen() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            GitLabIssueEventDTO event = createEvent("open", "opened", false);
            processor.process(event, createContext());

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("OPEN"),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void closedMapsToClosed() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            GitLabIssueEventDTO event = createEvent("close", "closed", false);
            processor.process(event, createContext());

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("CLOSED"),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void nullStateDefaultsToOpen() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            GitLabIssueEventDTO event = createEvent("open", null, false);
            processor.process(event, createContext());

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("OPEN"),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }
    }

    @ParameterizedTest
    @CsvSource({"0", "60"})
    void shouldKeepStoredIssueWhenHookHasAnEqualOrOlderVersion(long secondsNewer) {
        GitLabIssueEventDTO replay = createEvent("update", "opened", false);
        Instant version = Instant.parse("2026-01-31T18:03:35Z");
        Issue stored = createIssueEntity();
        stored.setTitle("Newer title");
        stored.setBody("Newer body");
        stored.setUpdatedAt(version.plusSeconds(secondsNewer));
        when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(stored));

        assertThat(processor.process(replay, createContext())).isSameAs(stored);

        assertThat(stored.getTitle()).isEqualTo("Newer title");
        assertThat(stored.getBody()).isEqualTo("Newer body");
        verifyNoInteractions(gitLabUserService);
    }

    @Nested
    class WebhookProcessing {

        @Test
        void processCreatesNewIssue() {
            Issue issue = createIssueEntity();
            // The locked read finds nothing; the read after the upsert finds the issue.
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            User author = createUserEntity();
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(author);

            GitLabIssueEventDTO event = createEvent("open", "opened", false);
            Issue result = processor.process(event, createContext());

            assertThat(result).isNotNull();
            assertThat(result.getProviderId()).isEqualTo(gitLabProvider.getId());

            ArgumentCaptor<ScmDomainEvent.IssueCreated> eventCaptor =
                    ArgumentCaptor.forClass(ScmDomainEvent.IssueCreated.class);
            verify(eventPublisher).publishEvent(eventCaptor.capture());
        }

        @Test
        void processMissingIdSkips() {
            var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                    null, null, "Title", "desc", "opened", "open", false, 90001L, null, null, null, null, null, null,
                    null, null);
            GitLabIssueEventDTO event =
                    new GitLabIssueEventDTO("issue", "issue", createUser(), createProject(), attrs, null, null, null);

            Issue result = processor.process(event, createContext());

            assertThat(result).isNull();
        }

        @Test
        void processClosedPublishesEvent() {
            Issue issue = createIssueEntity();
            // The fetch after the upsert reads the close.
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenAnswer(ignored -> {
                        issue.setState(Issue.State.CLOSED);
                        return Optional.of(issue);
                    });

            User author = createUserEntity();
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(author);

            GitLabIssueEventDTO event = createEvent("close", "closed", false);
            Issue result = processor.processClosed(event, createContext());

            assertThat(result).isNotNull();

            ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher).publishEvent(eventCaptor.capture());
            assertThat(eventCaptor.getValue()).isInstanceOf(ScmDomainEvent.IssueClosed.class);
        }

        @ParameterizedTest
        @CsvSource(
                nullValues = "null",
                value = {"null, COMPLETED", "422297, DUPLICATE"})
        void shouldStoreTheStateReasonTheSyncStoresWhenWebhookClosesAnIssue(
                @Nullable Long duplicatedToId, String stateReason) {
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(createIssueEntity()));
            var closed = createEvent("close", "closed", false);
            var attrs = Objects.requireNonNull(closed.objectAttributes());
            var duplicateAware = new GitLabIssueEventDTO(
                    closed.objectKind(),
                    closed.eventType(),
                    closed.user(),
                    closed.project(),
                    new GitLabIssueEventDTO.ObjectAttributes(
                            attrs.id(),
                            attrs.iid(),
                            attrs.title(),
                            attrs.description(),
                            attrs.state(),
                            attrs.action(),
                            attrs.confidential(),
                            attrs.authorId(),
                            attrs.assigneeId(),
                            attrs.milestoneId(),
                            attrs.createdAt(),
                            attrs.updatedAt(),
                            attrs.closedAt(),
                            duplicatedToId,
                            "Issue",
                            attrs.url()),
                    closed.labels(),
                    closed.assignees(),
                    closed.changes());

            processor.processClosed(duplicateAware, createContext());

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("CLOSED"),
                            eq(stateReason),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void processReopenedPublishesEvent() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenReturn(Optional.of(issue));

            User author = createUserEntity();
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(author);

            GitLabIssueEventDTO event = createEvent("reopen", "opened", false);
            Issue result = processor.processReopened(event, createContext());

            assertThat(result).isNotNull();

            ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());
            assertThat(eventCaptor.getAllValues())
                    .extracting(Object::getClass)
                    .containsExactlyInAnyOrder(ScmDomainEvent.IssueUpdated.class, ScmDomainEvent.IssueReopened.class);
        }
    }

    @Nested
    class ProcessUpdated {

        @Test
        void publishesIssueLabeledForEachAddedLabel() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenReturn(Optional.of(issue));
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(createUserEntity());
            when(issueRepository.save(any(Issue.class))).thenReturn(issue);
            Label bug = new Label();
            bug.setName("bug");
            when(labelRepository.findByRepositoryIdAndName(REPO_ID, "bug")).thenReturn(Optional.of(bug));

            processor.processUpdated(
                    createUpdateEventWithAddedLabel(new GitLabWebhookLabel(99L, "bug", "#ff0000")), createContext());

            ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, atLeastOnce()).publishEvent(captor.capture());
            assertThat(captor.getAllValues()).anyMatch(e -> e instanceof ScmDomainEvent.IssueLabeled);
        }

        @Test
        void noLabelChangePublishesNoIssueLabeled() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenReturn(Optional.of(issue));
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(createUserEntity());

            // An ordinary title/description edit (no changes.labels) must not trigger label-based
            // detection.
            processor.processUpdated(createUpdateEventWithChanges(titleChanged()), createContext());

            verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.IssueLabeled.class));
        }

        @Test
        void publishesIssueUpdatedNamingWhatTheChangesDiffSaysMoved() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenReturn(Optional.of(issue));
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(createUserEntity());

            processor.processUpdated(createUpdateEventWithChanges(titleChanged()), createContext());

            ArgumentCaptor<ScmDomainEvent.IssueUpdated> captor =
                    ArgumentCaptor.forClass(ScmDomainEvent.IssueUpdated.class);
            verify(eventPublisher).publishEvent(captor.capture());
            assertThat(captor.getValue().changedFields()).containsExactly("title");
        }

        @Test
        void publishesNothingWhenTheUpdateMovedNoFieldTheDomainNames() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenReturn(Optional.of(issue));
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(createUserEntity());

            // A due-date-only edit: GitLab still sends changes, but none of its keys is a field the
            // shared domain has a name for.
            processor.processUpdated(
                    createUpdateEventWithChanges(new GitLabIssueEventDTO.Changes(null, null, null, null, null, null)),
                    createContext());

            verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.IssueUpdated.class));
        }

        @Test
        void publishesOneIssueUpdatedForALabelAndAssigneeEditTogether() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenReturn(Optional.of(issue));
            when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                    .thenReturn(createUserEntity());

            processor.processUpdated(
                    createUpdateEventWithChanges(new GitLabIssueEventDTO.Changes(
                            new GitLabIssueEventDTO.LabelsChange(List.of(), List.of()),
                            null,
                            null,
                            new GitLabIssueEventDTO.AttributeChange(),
                            null,
                            null)),
                    createContext());

            ArgumentCaptor<ScmDomainEvent.IssueUpdated> captor =
                    ArgumentCaptor.forClass(ScmDomainEvent.IssueUpdated.class);
            verify(eventPublisher).publishEvent(captor.capture());
            assertThat(captor.getValue().changedFields()).containsExactly("relationships");
        }

        private GitLabIssueEventDTO.Changes titleChanged() {
            return new GitLabIssueEventDTO.Changes(
                    null, new GitLabIssueEventDTO.AttributeChange(), null, null, null, null);
        }
    }

    /** GitLab can create an issue at the number of a deleted one, whose row the mirror still holds (#6210). */
    @Nested
    class NumberHeldByAnotherIssue {

        private static final Instant STORED_VERSION = Instant.parse("2026-01-31T18:03:35Z");

        private Issue anotherIssue() {
            Issue other = createIssueEntity();
            other.setNativeId(RAW_ISSUE_ID + 1);
            other.setTitle("The deleted issue");
            other.setUpdatedAt(STORED_VERSION);
            return other;
        }

        @ParameterizedTest
        @CsvSource({"open, opened", "update, opened", "close, closed", "reopen, opened"})
        void shouldRefuseAHookWhenItsNumberHoldsAnotherIssue(String action, String state) {
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(anotherIssue()));
            GitLabIssueEventDTO event = createEvent(action, state, false);

            Issue result = switch (action) {
                case "update" -> processor.processUpdated(event, createContext());
                case "close" -> processor.processClosed(event, createContext());
                case "reopen" -> processor.processReopened(event, createContext());
                default -> processor.process(event, createContext());
            };

            assertThat(result).isNull();
            verifyNoCoreWrite();
            verify(issueRepository, never()).save(any(Issue.class));
            verifyNoInteractions(eventPublisher, gitLabUserService, labelRepository);
        }

        @ParameterizedTest
        @CsvSource({"-60", "0", "60"})
        void shouldRefuseASyncReadOfAnyVersionWhenItsNumberHoldsAnotherIssue(long secondsNewer) {
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(anotherIssue()));

            var result = processor.processFromSync(
                    syncData(STORED_VERSION.plusSeconds(secondsNewer)),
                    ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            assertThat(result).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            verifyNoCoreWrite();
            verifyNoInteractions(eventPublisher, gitLabUserService);
        }

        @Test
        void shouldRefuseAHookWhenAnotherIssueTookTheEmptyNumberFirst() {
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(anotherIssue()));
            whenTheGuardedWriteIsRefused();

            Issue result = processor.process(createEvent("open", "opened", false), createContext());

            assertThat(result).isNull();
            verifyNoInteractions(eventPublisher);
        }

        @Test
        void shouldRefuseASyncReadWhenAnotherIssueTookTheEmptyNumberFirst() {
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(anotherIssue()));
            whenTheGuardedWriteIsRefused();

            var result = processor.processFromSync(
                    syncData(STORED_VERSION), ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            assertThat(result).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            verifyNoInteractions(eventPublisher);
        }

        @Test
        void shouldWriteOnlyTheRowOfItsOwnIssue() {
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(createIssueEntity()));

            processor.processFromSync(
                    syncData(STORED_VERSION), ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));
            processor.process(createEvent("open", "opened", false), createContext());

            verify(issueRepository, times(2))
                    .upsertCore(
                            anyLong(), anyLong(), anyInt(), any(), any(), any(), any(), any(), any(), any(), any(),
                            any(), any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any(), eq(true),
                            any());
        }

        @Test
        void shouldTombstoneNothingWhenTheConfidentialHookNamesAnotherIssue() {
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(anotherIssue()));

            boolean purged = processor.purgeConfidential(createEvent("update", "opened", true), createContext());

            assertThat(purged).isFalse();
            verify(issueRepository)
                    .tombstoneConfidentialIssue(
                            eq(REPO_ID), eq(ISSUE_IID), eq(PROVIDER_ID), eq(RAW_ISSUE_ID), any(), any());
            verify(issueRepository, never()).tombstoneIssuesByRepositoryIdAndNumbers(any(), any(), any());
        }

        private void whenTheGuardedWriteIsRefused() {
            when(issueRepository.upsertCore(
                            anyLong(), anyLong(), anyInt(), any(), any(), any(), any(), any(), any(), any(), any(),
                            any(), any(), any(), any(), anyLong(), any(), any(), any(), any(), any(), any(), eq(true),
                            any()))
                    .thenReturn(0);
        }

        private void verifyNoCoreWrite() {
            verify(issueRepository, never())
                    .upsertCore(
                            anyLong(),
                            anyLong(),
                            anyInt(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyLong(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        private GitLabIssueProcessor.SyncIssueData syncData(Instant updatedAt) {
            return new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/" + RAW_ISSUE_ID,
                    String.valueOf(ISSUE_IID),
                    "The new issue",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    updatedAt.toString(),
                    updatedAt.toString(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
    }

    @Nested
    class SyncProcessing {

        @Test
        void processFromSyncCreatesIssue() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            User author = createUserEntity();
            when(gitLabUserService.findOrCreateUser(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                    .thenReturn(author);

            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Feature: Add user authentication",
                    "Implement OAuth2 authentication flow",
                    "opened",
                    false,
                    "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5",
                    "2026-01-31T18:03:35Z",
                    "2026-01-31T18:03:35Z",
                    null,
                    "gid://gitlab/User/90001",
                    "ab12cde",
                    "Muster, Max (Erika)",
                    "https://gitlab.lrz.de/uploads/avatar.png",
                    "https://gitlab.lrz.de/ab12cde",
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);
            Issue result = processor
                    .processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB))
                    .item();

            assertThat(result).isNotNull();
            assertThat(result.getProviderId()).isEqualTo(gitLabProvider.getId());

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("OPEN"),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @ParameterizedTest
        @CsvSource({"invalid-id, 5", "gid://gitlab/Issue/422296, not-a-number"})
        void shouldSkipTheIssueWhenItsGlobalIdOrIidIsMalformed(String globalId, String iid) {
            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    globalId,
                    iid,
                    "Title",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);
            var result = processor.processFromSync(
                    syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);
        }

        @Test
        void processFromSyncPublishesCreatedEvent() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);
            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            ArgumentCaptor<ScmDomainEvent.IssueCreated> eventCaptor =
                    ArgumentCaptor.forClass(ScmDomainEvent.IssueCreated.class);
            verify(eventPublisher).publishEvent(eventCaptor.capture());
        }

        @Test
        void processFromSyncLinksMilestone() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            Milestone milestone = new Milestone();
            milestone.setId(42L);
            milestone.setNumber(3);
            when(milestoneRepository.findByNumberAndRepositoryId(3, REPO_ID)).thenReturn(Optional.of(milestone));

            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    milestoneOfItem(3),
                    null,
                    null);
            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            eq(42L),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void shouldStoreAndLinkTheMilestoneOfTheAnswerWhenItIsNotKnownYet() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            Milestone milestone = new Milestone();
            milestone.setId(43L);
            when(milestoneRepository.findByNumberAndRepositoryId(99, REPO_ID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(milestone));

            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    milestoneOfItem(99),
                    null,
                    null);
            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            eq(43L),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
            verify(milestoneRepository)
                    .insertIfAbsent(
                            eq(7099L),
                            eq(PROVIDER_ID),
                            eq(99),
                            eq("Sprint"),
                            any(),
                            eq("OPEN"),
                            any(),
                            any(),
                            anyInt(),
                            anyInt(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any());
        }

        @Test
        void processFromSyncWithoutMilestone() {
            Issue issue = createIssueEntity();
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(issue));

            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);
            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(milestoneRepository, never()).findByNumberAndRepositoryId(anyInt(), anyLong());
        }

        @ParameterizedTest
        @EnumSource(
                value = Issue.State.class,
                names = {"OPEN", "CLOSED"})
        void shouldNotPublishAnUpdateForAnUnchangedExistingIssue(Issue.State state) {
            Issue issue = createIssueEntity();
            issue.setState(state);
            // Issue already exists
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(issue))
                    .thenReturn(Optional.of(issue));

            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    state.name(),
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);
            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.IssueUpdated.class));
        }

        @ParameterizedTest
        @EnumSource(
                value = Issue.State.class,
                names = {"OPEN", "CLOSED"})
        void shouldPublishSyncDiscoveredBodyChangesForExistingIssues(Issue.State state) {
            Issue previous = createIssueEntity();
            previous.setState(state);
            previous.setBody("Unconfirmed outcome");
            Issue current = createIssueEntity();
            current.setState(state);
            current.setBody("Outcome confirmed");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.of(previous))
                    .thenReturn(Optional.of(current));
            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    current.getTitle(),
                    current.getBody(),
                    state.name(),
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);

            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            var event = ArgumentCaptor.forClass(ScmDomainEvent.IssueUpdated.class);
            verify(eventPublisher).publishEvent(event.capture());
            assertThat(event.getValue().changedFields()).containsExactly("body");
            assertThat(event.getValue().context().isSync()).isTrue();
            assertThat(event.getValue().issue().state()).isEqualTo(state);
        }

        @Test
        void shouldMapCompletedStateReasonWhenClosedWithNoOtherSignal() {
            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "closed",
                    false,
                    "https://example.com",
                    null,
                    null,
                    "2026-02-01T10:00:00Z",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null);

            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("CLOSED"),
                            eq("COMPLETED"),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void shouldMapDuplicateStateReasonWhenClosedAsDuplicateOfPresent() {
            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "closed",
                    false,
                    "https://example.com",
                    null,
                    null,
                    "2026-02-01T10:00:00Z",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    "gid://gitlab/Issue/999");

            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("CLOSED"),
                            eq("DUPLICATE"),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void shouldResolveIssueTypeIdWhenTypeNameMatches() {
            Organization organization = new Organization();
            organization.setId(42L);
            testRepo.setOrganization(organization);

            IssueType taskType = new IssueType();
            taskType.setId(1L);
            taskType.setNativeId("gid://gitlab/IssueType/1");

            when(issueTypeRepository.findByOrganizationIdAndNameIgnoreCase(42L, "Task"))
                    .thenReturn(Optional.of(taskType));

            var syncData = new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    "TASK",
                    null);

            processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            eq("OPEN"),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            eq(1L),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void shouldHumaniseMultiWordTypeNameBeforeLookup() {
            // Multiword issue types exercise underscore-to-space conversion before case-insensitive lookup.
            var organization = new Organization();
            organization.setId(42L);
            testRepo.setOrganization(organization);

            IssueType testCaseType = new IssueType();
            testCaseType.setId(7L);
            testCaseType.setNativeId("gid://gitlab/IssueType/7");
            when(issueTypeRepository.findByOrganizationIdAndNameIgnoreCase(42L, "Test Case"))
                    .thenReturn(Optional.of(testCaseType));

            processor.processFromSync(
                    syncDataWithType("TEST_CASE"),
                    ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueTypeRepository).findByOrganizationIdAndNameIgnoreCase(42L, "Test Case");
            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            eq(7L),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void shouldFallBackToProviderScopedLookupForSubgroupOrg() {
            // A subgroup org has no issue types of its own: the org-scoped lookup misses, and the
            // nearest parent group's type answers.
            var organization = new Organization();
            organization.setId(99L);
            testRepo.setOrganization(organization);

            when(issueTypeRepository.findByOrganizationIdAndNameIgnoreCase(99L, "Task"))
                    .thenReturn(Optional.empty());
            IssueType parentGroups = new IssueType();
            parentGroups.setId(101L);
            parentGroups.setNativeId("gid://gitlab/IssueType/global-1");
            when(issueTypeRepository.findInNearestParentGroupByName(99L, "Task"))
                    .thenReturn(Optional.of(parentGroups));

            processor.processFromSync(
                    syncDataWithType("TASK"), ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueTypeRepository).findInNearestParentGroupByName(99L, "Task");
            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            eq(101L),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        @Test
        void shouldResolveNullIssueTypeWhenOrganizationMissing() {
            testRepo.setOrganization(null);

            processor.processFromSync(
                    syncDataWithType("TASK"), ProcessingContext.forSync(1L, testRepo, IdentityProviderType.GITLAB));

            verify(issueRepository)
                    .upsertCore(
                            eq(RAW_ISSUE_ID),
                            eq(PROVIDER_ID),
                            eq(ISSUE_IID),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            eq(REPO_ID),
                            any(),
                            eq((Long) null),
                            any(),
                            any(),
                            any(),
                            any(),
                            anyBoolean(),
                            any());
        }

        private GitLabIssueProcessor.SyncIssueData syncDataWithType(String typeName) {
            return new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/422296",
                    "5",
                    "Title",
                    null,
                    "opened",
                    false,
                    "https://example.com",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    typeName,
                    null);
        }
    }

    private ProcessingContext createContext() {
        return ProcessingContext.forWebhook(1L, testRepo, "open", IdentityProviderType.GITLAB);
    }

    private static GitLabMilestoneDTO milestoneOfItem(int iid) {
        return new GitLabMilestoneDTO(
                7000L + iid, iid, "Sprint", null, "active", null, null, null, false, null, null, null, null);
    }

    private Issue createIssueEntity() {
        Issue issue = new Issue();
        issue.setId(ENTITY_ISSUE_ID);
        issue.setNativeId(RAW_ISSUE_ID);
        issue.setNumber(ISSUE_IID);
        issue.setTitle("Feature: Add user authentication");
        issue.setState(Issue.State.OPEN);
        issue.setRepository(testRepo);
        issue.setLabels(new HashSet<>());
        issue.setAssignees(new HashSet<>());
        return issue;
    }

    private User createUserEntity() {
        User user = new User();
        user.setId(ENTITY_USER_ID);
        user.setLogin("ab12cde");
        user.setName("Muster, Max (Erika)");
        return user;
    }

    private GitLabIssueEventDTO createEvent(String action, @Nullable String state, boolean confidential) {
        var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                RAW_ISSUE_ID,
                ISSUE_IID,
                "Feature: Add user authentication",
                "Implement OAuth2 authentication flow",
                state,
                action,
                confidential,
                RAW_USER_ID,
                null,
                null,
                "2026-01-31 19:03:35 +0100",
                "2026-01-31 19:03:35 +0100",
                null,
                null,
                null,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5");
        return new GitLabIssueEventDTO(
                "issue",
                confidential ? "confidential_issue" : "issue",
                createUser(),
                createProject(),
                attrs,
                List.of(new GitLabWebhookLabel(85907L, "enhancement", "#a2eeef")),
                null,
                null);
    }

    private GitLabIssueEventDTO createUpdateEventWithChanges(GitLabIssueEventDTO.Changes changes) {
        return withChanges(null, changes);
    }

    private GitLabIssueEventDTO createUpdateEventWithAddedLabel(GitLabWebhookLabel addedLabel) {
        return withChanges(
                addedLabel,
                new GitLabIssueEventDTO.Changes(
                        new GitLabIssueEventDTO.LabelsChange(List.of(), List.of(addedLabel)),
                        null,
                        null,
                        null,
                        null,
                        null));
    }

    private GitLabIssueEventDTO withChanges(
            @Nullable GitLabWebhookLabel addedLabel, GitLabIssueEventDTO.Changes changes) {
        var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                RAW_ISSUE_ID,
                ISSUE_IID,
                "Feature: Add user authentication",
                "Implement OAuth2 authentication flow",
                "opened",
                "update",
                false,
                RAW_USER_ID,
                null,
                null,
                "2026-01-31 19:03:35 +0100",
                "2026-01-31 19:03:35 +0100",
                null,
                null,
                null,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5");
        return new GitLabIssueEventDTO(
                "issue",
                "issue",
                createUser(),
                createProject(),
                attrs,
                addedLabel == null ? List.of() : List.of(addedLabel),
                null,
                changes);
    }

    private GitLabWebhookUser createUser() {
        return new GitLabWebhookUser(
                RAW_USER_ID,
                "ab12cde",
                "Muster, Max (Erika)",
                "https://gitlab.lrz.de/uploads/-/system/user/avatar/90001/avatar.png",
                null);
    }

    private GitLabWebhookProject createProject() {
        return new GitLabWebhookProject(
                246765L,
                "demo-repository",
                "https://gitlab.lrz.de/hephaestustest/demo-repository",
                "hephaestustest/demo-repository");
    }

    /**
     * DTO-level coverage for {@code GitLabIssueEventDTO.addedLabels()} — the current-minus-previous
     * delta. Independent of processor mocking so the filter logic is pinned directly.
     */
    @Nested
    class AddedLabelsDelta {

        private GitLabIssueEventDTO eventWithLabelChange(
                @Nullable List<GitLabWebhookLabel> previous, List<GitLabWebhookLabel> current) {
            var changes = new GitLabIssueEventDTO.Changes(
                    new GitLabIssueEventDTO.LabelsChange(previous, current), null, null, null, null, null);
            return new GitLabIssueEventDTO("issue", "issue", null, null, null, List.of(), null, changes);
        }

        @Test
        void onlyEmitsLabelsAbsentFromPrevious() {
            // current = {1,2}, previous = {1}: only id=2 is newly added; the re-sent id=1 must NOT
            // re-emit.
            var label1 = new GitLabWebhookLabel(1L, "bug", "#ff0000");
            var label2 = new GitLabWebhookLabel(2L, "feature", "#00ff00");

            var added = eventWithLabelChange(List.of(label1), List.of(label1, label2))
                    .addedLabels();

            assertThat(added).extracting(GitLabWebhookLabel::id).containsExactly(2L);
        }

        @Test
        void emitsNothingWhenLabelAlreadyPresent() {
            // An unrelated edit that re-sends an existing label (previous == current) must not
            // trigger
            // IssueLabeled.
            var label1 = new GitLabWebhookLabel(1L, "bug", "#ff0000");

            var added = eventWithLabelChange(List.of(label1), List.of(label1)).addedLabels();

            assertThat(added).isEmpty();
        }

        @Test
        void treatsNullPreviousAsAllAdded() {
            var label1 = new GitLabWebhookLabel(1L, "bug", "#ff0000");

            var added = eventWithLabelChange(null, List.of(label1)).addedLabels();

            assertThat(added).extracting(GitLabWebhookLabel::id).containsExactly(1L);
        }

        @Test
        void emptyWhenNoLabelChangeSection() {
            // No changes diff at all → an ordinary title/description edit never spuriously adds
            // labels.
            var event = new GitLabIssueEventDTO("issue", "issue", null, null, null, List.of(), null, null);

            assertThat(event.addedLabels()).isEmpty();
        }
    }
}
