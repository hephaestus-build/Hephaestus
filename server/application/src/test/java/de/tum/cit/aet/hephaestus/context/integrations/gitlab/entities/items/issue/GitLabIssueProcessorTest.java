package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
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
    private GitLabLabelProcessor labels;

    @Mock
    private GitLabMilestoneProcessor milestones;

    @Mock
    private GitLabUserService gitLabUserService;

    @Mock
    private GitLabIssueRepository issueRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private GitLabIssueProcessor processor;
    private Project testRepo;

    @BeforeEach
    void setUp() {
        processor = new GitLabIssueProcessor(
                gitLabUserService,
                issueRepository,
                milestones,
                mock(EntityManager.class),
                mock(ProviderUserRepository.class),
                eventPublisher,
                new GitLabItemIdentity(new SimpleMeterRegistry()),
                mock(GitLabDeletedItems.class),
                labels);
        testRepo = new Project();
        testRepo.setId(REPO_ID);
        testRepo.setServerId(PROVIDER_ID);
        testRepo.setPathWithNamespace("acme/widgets");
        lenient().when(issueRepository.saveAndFlush(any(GitLabIssue.class))).thenAnswer(call -> {
            GitLabIssue issue = call.getArgument(0);
            issue.setId(ENTITY_ISSUE_ID);
            return issue;
        });
    }

    private void newRow() {
        var row = new GitLabIssue();
        row.setNativeId(RAW_ISSUE_ID);
        row.setServerId(PROVIDER_ID);
        row.setProject(testRepo);
        row.setIid(ISSUE_IID);
        when(issueRepository.insertIfAbsent(PROVIDER_ID, RAW_ISSUE_ID, REPO_ID, ISSUE_IID))
                .thenReturn(1);
        when(issueRepository.lock(REPO_ID, ISSUE_IID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(row));
    }

    @Test
    void shouldSkipWhenWebhookIsConfidential() {
        assertThat(processor.process(createEvent("open", "opened", true), createContext()))
                .isNull();
        verifyNoInteractions(issueRepository, eventPublisher);
    }

    @Test
    void shouldHidePublicCopyWhenHookIsConfidential() {
        var issue = createIssueEntity();
        when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(issue));
        assertThat(processor.purgeConfidential(createEvent("update", "opened", true), createContext()))
                .isTrue();
        assertThat(issue.isConfidential()).isTrue();
        assertThat(issue.getDeletedAt()).isNotNull();
    }

    @Test
    void shouldSkipWhenConfidentialIssueHasNoStoredCopy() {
        assertThat(processor.purgeConfidential(createEvent("update", "opened", true), createContext()))
                .isFalse();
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
    void shouldHideConfidentialIssueWhenSyncHasNoVersion() {

        var issue = createIssueEntity();
        when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(issue));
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
        var result = processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo));

        assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);

        assertThat(issue.getDeletedAt()).isNotNull();
    }

    @ParameterizedTest
    @CsvSource(
            value = {"opened,OPENED", "closed,CLOSED", "null,OPENED"},
            nullValues = "null")
    void shouldStoreStateWhenHookCreatesIssue(@Nullable String state, GitLabIssue.State expected) {
        newRow();
        var result = Objects.requireNonNull(processor.process(createEvent("open", state, false), createContext()));
        assertThat(result.getState()).isEqualTo(expected);
        verify(eventPublisher).publishEvent(any(ScmDomainEvent.IssueCreated.class));
    }

    @ParameterizedTest
    @CsvSource({"0", "60"})
    void shouldKeepStoredIssueWhenHookHasAnEqualOrOlderVersion(long secondsNewer) {
        GitLabIssueEventDTO replay = createEvent("update", "opened", false);
        Instant version = Instant.parse("2026-01-31T18:03:35Z");
        GitLabIssue stored = createIssueEntity();
        stored.setTitle("Newer title");
        stored.setDescription("Newer body");
        stored.setUpdatedAt(version.plusSeconds(secondsNewer));
        when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(stored));

        assertThat(processor.process(replay, createContext())).isSameAs(stored);

        assertThat(stored.getTitle()).isEqualTo("Newer title");
        assertThat(stored.getDescription()).isEqualTo("Newer body");
        verifyNoInteractions(gitLabUserService);
    }

    @Test
    void shouldSkipWhenHookHasNoId() {
        var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                null, null, "Title", "desc", "opened", "open", false, 90001L, null, null, null, null, null, null, null,
                null);
        GitLabIssueEventDTO event =
                new GitLabIssueEventDTO("issue", "issue", createUser(), createProject(), attrs, null, null, null);

        GitLabIssue result = processor.process(event, createContext());

        assertThat(result).isNull();
    }

    @Test
    void shouldPublishCloseWhenHookClosesIssue() {
        GitLabIssue issue = createIssueEntity();

        when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(issue));
        ProviderUser author = createUserEntity();
        when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                .thenReturn(author);

        GitLabIssueEventDTO event = createEvent("close", "closed", false);
        GitLabIssue result = processor.processClosed(event, createContext());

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
        when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(createIssueEntity()));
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

        assertThat(Objects.requireNonNull(processor.processClosed(duplicateAware, createContext()))
                        .isClosedAsDuplicate())
                .isEqualTo(stateReason.equals("DUPLICATE"));
    }

    @Test
    void shouldPublishReopenWhenHookReopensIssue() {
        GitLabIssue issue = createIssueEntity();
        when(issueRepository.lock(REPO_ID, ISSUE_IID))
                .thenReturn(Optional.of(issue))
                .thenReturn(Optional.of(issue));

        ProviderUser author = createUserEntity();
        when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), eq(PROVIDER_ID)))
                .thenReturn(author);

        GitLabIssueEventDTO event = createEvent("reopen", "opened", false);
        GitLabIssue result = processor.processReopened(event, createContext());

        assertThat(result).isNotNull();

        ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getAllValues())
                .extracting(Object::getClass)
                .containsExactlyInAnyOrder(ScmDomainEvent.IssueUpdated.class, ScmDomainEvent.IssueReopened.class);
    }

    @Nested
    class ProcessUpdated {

        @Test
        void shouldReportChangedFieldsWhenTitleChanges() {
            GitLabIssue issue = createIssueEntity();
            when(issueRepository.lock(REPO_ID, ISSUE_IID))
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
        void shouldPublishNothingWhenNoReviewFieldChanges() {
            GitLabIssue issue = createIssueEntity();
            when(issueRepository.lock(REPO_ID, ISSUE_IID))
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
        void shouldPublishOneUpdateWhenLabelsAndAssigneesChange() {
            GitLabIssue issue = createIssueEntity();
            when(issueRepository.lock(REPO_ID, ISSUE_IID))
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

        private GitLabIssue anotherIssue() {
            GitLabIssue other = createIssueEntity();
            other.setNativeId(RAW_ISSUE_ID + 1);
            other.setTitle("The deleted issue");
            other.setUpdatedAt(STORED_VERSION);
            return other;
        }

        @ParameterizedTest
        @CsvSource({"open, opened", "update, opened", "close, closed", "reopen, opened"})
        void shouldRefuseAHookWhenItsNumberHoldsAnotherIssue(String action, String state) {
            when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(anotherIssue()));
            GitLabIssueEventDTO event = createEvent(action, state, false);

            GitLabIssue result = switch (action) {
                case "update" -> processor.processUpdated(event, createContext());
                case "close" -> processor.processClosed(event, createContext());
                case "reopen" -> processor.processReopened(event, createContext());
                default -> processor.process(event, createContext());
            };

            assertThat(result).isNull();
            verifyNoCoreWrite();
            verify(issueRepository, never()).save(any(GitLabIssue.class));
            verifyNoInteractions(eventPublisher, gitLabUserService, labels);
        }

        @ParameterizedTest
        @CsvSource({"-60", "0", "60"})
        void shouldRefuseASyncReadOfAnyVersionWhenItsNumberHoldsAnotherIssue(long secondsNewer) {
            when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(anotherIssue()));

            var result = processor.processFromSync(
                    syncData(STORED_VERSION.plusSeconds(secondsNewer)), ProcessingContext.forSync(1L, testRepo));

            assertThat(result).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            verifyNoCoreWrite();
            verifyNoInteractions(eventPublisher, gitLabUserService);
        }

        @Test
        void shouldTombstoneNothingWhenTheConfidentialHookNamesAnotherIssue() {
            when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(anotherIssue()));

            boolean purged = processor.purgeConfidential(createEvent("update", "opened", true), createContext());

            assertThat(purged).isFalse();
            verifyNoCoreWrite();
        }

        @ParameterizedTest
        @CsvSource({"true", "false"})
        void shouldRefuseWhenAnotherIssueTookTheEmptyNumberFirst(boolean sync) {
            when(issueRepository.lock(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(anotherIssue()));
            if (sync)
                assertThat(processor.processFromSync(syncData(STORED_VERSION), ProcessingContext.forSync(1L, testRepo)))
                        .isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            else
                assertThat(processor.process(createEvent("open", "opened", false), createContext()))
                        .isNull();
            verifyNoCoreWrite();
            verifyNoInteractions(eventPublisher, gitLabUserService);
        }

        private void verifyNoCoreWrite() {
            verify(issueRepository, never()).saveAndFlush(any(GitLabIssue.class));
        }

        @Test
        void shouldFillWithoutEventsWhenVersionEqualsPlaceholder() {
            var issue = createIssueEntity();
            issue.setTitle(null);
            issue.setAuthor(null);
            issue.setUpdatedAt(STORED_VERSION);
            when(issueRepository.lock(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(issue));
            processor.processFromSync(syncData(STORED_VERSION), ProcessingContext.forSync(1L, testRepo));
            assertThat(issue.getTitle()).isEqualTo("The new issue");
            assertThat(issue.getDescription()).isEqualTo("Details");
            assertThat(issue.getWebUrl()).isEqualTo("https://example.com");
            verifyNoInteractions(eventPublisher);
        }

        private GitLabIssueProcessor.SyncIssueData syncData(Instant updatedAt) {
            return new GitLabIssueProcessor.SyncIssueData(
                    "gid://gitlab/Issue/" + RAW_ISSUE_ID,
                    String.valueOf(ISSUE_IID),
                    "The new issue",
                    "Details",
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
        var result = processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo));

        assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = GitLabIssue.State.class,
            names = {"OPENED", "CLOSED"})
    void shouldNotPublishAnUpdateForAnUnchangedExistingIssue(GitLabIssue.State state) {
        GitLabIssue issue = createIssueEntity();
        issue.setTitle("Title");
        issue.setState(state);
        // GitLabIssue already exists
        when(issueRepository.lock(REPO_ID, ISSUE_IID))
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
        processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo));

        verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.IssueUpdated.class));
    }

    @ParameterizedTest
    @EnumSource(
            value = GitLabIssue.State.class,
            names = {"OPENED", "CLOSED"})
    void shouldPublishSyncDiscoveredBodyChangesForExistingIssues(GitLabIssue.State state) {
        GitLabIssue previous = createIssueEntity();
        previous.setState(state);
        previous.setDescription("Unconfirmed outcome");
        GitLabIssue current = createIssueEntity();
        current.setState(state);
        current.setDescription("Outcome confirmed");
        when(issueRepository.lock(REPO_ID, ISSUE_IID))
                .thenReturn(Optional.of(previous))
                .thenReturn(Optional.of(current));
        var syncData = new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/422296",
                "5",
                current.getTitle(),
                current.getDescription(),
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

        processor.processFromSync(syncData, ProcessingContext.forSync(1L, testRepo));

        var event = ArgumentCaptor.forClass(ScmDomainEvent.IssueUpdated.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().changedFields()).containsExactly("body");
        assertThat(event.getValue().context().isSync()).isTrue();

        assertThat(previous.getState()).isEqualTo(state);
    }

    @ParameterizedTest
    @CsvSource(
            value = {"null,COMPLETED", "gid://gitlab/Issue/1,DUPLICATE"},
            nullValues = "null")
    void shouldReportReasonWhenSyncClosesIssue(@Nullable String duplicate, String expected) {
        newRow();
        var data = new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/422296",
                "5",
                "Title",
                null,
                "closed",
                false,
                null,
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
                "TEST_CASE",
                duplicate);
        var issue = Objects.requireNonNull(processor
                .processFromSync(data, ProcessingContext.forSync(1L, testRepo))
                .item());
        assertThat(issue.getType()).isEqualTo("Test Case");
        assertThat(issue.isClosedAsDuplicate()).isEqualTo(expected.equals("DUPLICATE"));
        verify(eventPublisher).publishEvent(any(ScmDomainEvent.IssueCreated.class));
        verify(eventPublisher).publishEvent(any(ScmDomainEvent.IssueClosed.class));
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void shouldLinkOnlyTheReportedMilestoneWhenSyncReadsAnIssue(boolean named) {
        newRow();
        var dto = named ? milestoneOfItem(1) : null;
        var milestone = named ? new GitLabMilestone() : null;
        if (milestone != null) milestone.setTitle("Sprint");
        when(milestones.findOrCreate(dto, testRepo)).thenReturn(milestone);
        var data = new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/422296",
                "5",
                "Title",
                null,
                "opened",
                false,
                null,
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
                dto,
                null,
                null);
        var result = Objects.requireNonNull(processor
                .processFromSync(data, ProcessingContext.forSync(1L, testRepo))
                .item());
        assertThat(result.getMilestone()).isSameAs(milestone);
    }

    private ProcessingContext createContext() {
        return ProcessingContext.forWebhook(1L, testRepo, "open");
    }

    private static GitLabMilestoneDTO milestoneOfItem(int iid) {
        return new GitLabMilestoneDTO(7000L + iid, iid, "Sprint", null, "active", null, null, null, false, null, null);
    }

    private GitLabIssue createIssueEntity() {
        GitLabIssue issue = new GitLabIssue();
        issue.setId(ENTITY_ISSUE_ID);
        issue.setServerId(PROVIDER_ID);
        issue.setCreatedAt(Instant.parse("2026-01-31T18:03:35Z"));
        issue.setNativeId(RAW_ISSUE_ID);
        issue.setIid(ISSUE_IID);
        issue.setTitle("Feature: Add user authentication");
        issue.setState(GitLabIssue.State.OPENED);
        issue.setProject(testRepo);
        issue.setLabels(new HashSet<>());
        issue.setAssignees(new HashSet<>());
        return issue;
    }

    private ProviderUser createUserEntity() {
        ProviderUser user = new ProviderUser();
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
                "issue", "issue", createUser(), createProject(), attrs, List.of(), null, changes);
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
}
