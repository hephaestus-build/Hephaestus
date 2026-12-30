package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedMergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabDiffNoteWebhookProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;

/** The envelope {@code user} of a note webhook is who acted; the note and its parent each name their own author. */
@Tag("unit")
class GitLabIssueCommentProcessorTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 2L;
    private static final long REPO_ID = 1L;
    private static final long SCOPE_ID = 3L;
    private static final long NOTE_ID = 4_406_174L;
    private static final int ISSUE_IID = 5;
    private static final int MR_IID = 2;
    private static final long AUTHOR_NATIVE_ID = 90_001L;
    private static final long EDITOR_NATIVE_ID = 90_002L;
    private static final long PARENT_AUTHOR_NATIVE_ID = 90_003L;

    @Mock
    private GitLabUserService gitLabUserService;

    @Mock
    private IssueCommentRepository commentRepository;

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private LabelRepository labelRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private GitLabDiffNoteWebhookProcessor diffNotes;

    private GitLabIssueCommentProcessor processor;
    private ProcessingContext context;

    @Mock
    private EntityManager entityManager;

    @Mock
    private DeletedItems deletedItems;

    @BeforeEach
    void setUp() {
        processor = new GitLabIssueCommentProcessor(
                gitLabUserService,
                commentRepository,
                diffNotes,
                issueRepository,
                pullRequestRepository,
                userRepository,
                labelRepository,
                eventPublisher,
                entityManager,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                new GitLabItemIdentity(new SimpleMeterRegistry()),
                deletedItems);

        IdentityProvider provider = new IdentityProvider();
        provider.setId(PROVIDER_ID);
        provider.setType(IdentityProviderType.GITLAB);
        Repository repository = new Repository();
        repository.setId(REPO_ID);
        repository.setNativeId(246765L);
        repository.setNameWithOwner("hephaestustest/demo-repository");
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        context = ProcessingContext.forWebhook(SCOPE_ID, repository, "update", IdentityProviderType.GITLAB);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAttributeTheNoteToItsAuthorWhenSomeoneElseEditsIt(boolean mergeRequest) {
        storedParent(mergeRequest);
        User author = user(200L, AUTHOR_NATIVE_ID);
        when(userRepository.findByNativeIdAndProviderId(AUTHOR_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(author));
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.empty());
        savesComments();

        IssueComment saved = process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null));

        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isSameAs(author);
        verify(gitLabUserService, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheStoredAuthorWhenAnEditNamesNoAuthor(boolean mergeRequest) {
        Issue parent = storedParent(mergeRequest);
        User author = user(200L, AUTHOR_NATIVE_ID);
        IssueComment stored = new IssueComment();
        stored.setId(10L);
        stored.setNativeId(NOTE_ID);
        stored.setIssue(parent);
        stored.setAuthor(author);
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        savesComments();

        IssueComment saved = process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, null, null));

        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isSameAs(author);
        verify(gitLabUserService, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
        verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.CommentAuthorCorrected.class));
    }

    @Test
    void shouldLeaveTheAuthorUnknownWhenANewNoteNamesNoAuthor() {
        storedParent(false);
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.empty());
        savesComments();

        IssueComment saved = process(false, event(false, EDITOR_NATIVE_ID, null, null));

        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isNull();
        verify(gitLabUserService, never()).findOrCreateUser(any(GitLabWebhookUser.class), anyLong());
    }

    @Test
    void shouldStoreTheIssueAuthorWhenANoteCreatesAnIssueStub() {
        when(issueRepository.lockByRepositoryIdAndNumber(REPO_ID, ISSUE_IID)).thenReturn(Optional.empty());
        when(issueRepository.save(any(Issue.class))).thenAnswer(invocation -> {
            Issue issue = invocation.getArgument(0);
            issue.setId(100L);
            return issue;
        });
        User commenter = newNoteByItsCommenter();
        User parentAuthor = parentAuthorIsStored();

        IssueComment saved = process(false, event(false, AUTHOR_NATIVE_ID, AUTHOR_NATIVE_ID, PARENT_AUTHOR_NATIVE_ID));

        ArgumentCaptor<Issue> stub = ArgumentCaptor.forClass(Issue.class);
        verify(issueRepository).save(stub.capture());
        assertThat(stub.getValue().getAuthor()).isSameAs(parentAuthor);
        assertThat(stub.getValue().getBody()).isEqualTo("Implement OAuth2 authentication flow");
        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isSameAs(commenter);
    }

    @Test
    void shouldStoreTheMergeRequestAuthorWhenANoteCreatesAMergeRequestStub() {
        when(pullRequestRepository.findForUpdateByRepositoryIdAndNumber(REPO_ID, MR_IID))
                .thenReturn(Optional.empty());
        when(pullRequestRepository.save(any(PullRequest.class))).thenAnswer(invocation -> {
            PullRequest pullRequest = invocation.getArgument(0);
            pullRequest.setId(101L);
            return pullRequest;
        });
        User commenter = newNoteByItsCommenter();
        User parentAuthor = parentAuthorIsStored();

        IssueComment saved = process(true, event(true, AUTHOR_NATIVE_ID, AUTHOR_NATIVE_ID, PARENT_AUTHOR_NATIVE_ID));

        ArgumentCaptor<PullRequest> stub = ArgumentCaptor.forClass(PullRequest.class);
        verify(pullRequestRepository).save(stub.capture());
        assertThat(stub.getValue().getAuthor()).isSameAs(parentAuthor);
        assertThat(stub.getValue().getBody()).isEqualTo("This MR implements OAuth2 authentication.");
        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isSameAs(commenter);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreEmptyWordsWhenANewNoteWebhookCarriesNone(boolean mergeRequest) {
        storedParent(mergeRequest);
        User commenter = newNoteByItsCommenter();

        IssueComment saved = process(mergeRequest, event(mergeRequest, AUTHOR_NATIVE_ID, AUTHOR_NATIVE_ID, null, null));

        assertThat(saved).isNotNull();
        assertThat(saved.getBody()).isEmpty();
        assertThat(saved.getAuthor()).isSameAs(commenter);
    }

    @Test
    void shouldStoreEmptyWordsWhenASyncedNewNoteCarriesNone() {
        Issue parent = new Issue();
        parent.setId(100L);
        parent.setProviderId(Objects.requireNonNull(context.providerId()));
        parent.setRepository(Objects.requireNonNull(context.repository()));
        when(issueRepository.findById(100L)).thenReturn(Optional.of(parent));
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.empty());
        savesComments();

        IssueComment saved = processor.processFromSync(
                new GitLabIssueCommentProcessor.SyncNoteData(
                        NOTE_ID, null, null, null, null, null, null, null, null, "2026-01-31T18:27:14Z", null),
                parent,
                PROVIDER_ID,
                SCOPE_ID,
                null,
                CommentRead.UNCONFIRMED);

        assertThat(saved).isNotNull();
        assertThat(saved.getBody()).isEmpty();
    }

    @Test
    void shouldKeepTheStoredWordsWhenAnEditCarriesNone() {
        Issue parent = storedParent(false);
        IssueComment stored = new IssueComment();
        stored.setId(10L);
        stored.setNativeId(NOTE_ID);
        stored.setIssue(parent);
        stored.setBody("Original words");
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        savesComments();

        IssueComment saved = process(false, event(false, EDITOR_NATIVE_ID, null, null, null));

        assertThat(saved).isNotNull();
        assertThat(saved.getBody()).isEqualTo("Original words");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreNobodyAsTheStubAuthorWhenThePayloadNamesNone(boolean mergeRequest) {
        if (mergeRequest) {
            when(pullRequestRepository.findForUpdateByRepositoryIdAndNumber(REPO_ID, MR_IID))
                    .thenReturn(Optional.empty());
            when(pullRequestRepository.save(any(PullRequest.class))).thenAnswer(invocation -> {
                PullRequest pullRequest = invocation.getArgument(0);
                pullRequest.setId(101L);
                return pullRequest;
            });
        } else {
            when(issueRepository.lockByRepositoryIdAndNumber(REPO_ID, ISSUE_IID))
                    .thenReturn(Optional.empty());
            when(issueRepository.save(any(Issue.class))).thenAnswer(invocation -> {
                Issue issue = invocation.getArgument(0);
                issue.setId(100L);
                return issue;
            });
        }
        newNoteByItsCommenter();

        process(mergeRequest, event(mergeRequest, AUTHOR_NATIVE_ID, AUTHOR_NATIVE_ID, null));

        Issue stub;
        if (mergeRequest) {
            ArgumentCaptor<PullRequest> saved = ArgumentCaptor.forClass(PullRequest.class);
            verify(pullRequestRepository).save(saved.capture());
            stub = saved.getValue();
        } else {
            ArgumentCaptor<Issue> saved = ArgumentCaptor.forClass(Issue.class);
            verify(issueRepository).save(saved.capture());
            stub = saved.getValue();
        }
        assertThat(stub.getAuthor()).isNull();
    }

    /** An erased person's new note is stored nowhere, and neither is its parent (#6188). */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWriteNothingForANoteOfAnErasedAuthor(boolean mergeRequest) {
        when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(true);

        assertThat(process(
                        mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, PARENT_AUTHOR_NATIVE_ID)))
                .isNull();

        verify(commentRepository, never()).withhold(anyLong());
        verify(commentRepository, never()).save(any(IssueComment.class));
        verify(issueRepository, never()).save(any());
        verify(pullRequestRepository, never()).save(any());
        verifyNoInteractions(userRepository, eventPublisher);
    }

    /**
     * A note that an earlier release stored under its editor loses its words and author when GitLab names an erased
     * author, as their erasure could not find it, and the editor keeps no credit for it (#6206). The row is locked
     * first and reloaded after the write.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWithholdAStoredNoteWhenAWebhookNamesAnErasedAuthor(boolean mergeRequest) {
        when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(true);
        IssueComment stored = storedNote(storedParent(mergeRequest));
        when(commentRepository.withhold(10L)).thenReturn(1);

        assertThat(process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null)))
                .isNull();

        var order = inOrder(commentRepository, entityManager, eventPublisher);
        order.verify(commentRepository).findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID);
        order.verify(commentRepository).withhold(10L);
        order.verify(entityManager).refresh(stored);
        order.verify(eventPublisher)
                .publishEvent(argThat((Object event) -> event instanceof ScmDomainEvent.CommentAuthorCorrected corrected
                        && corrected.commentId() == 10L
                        && corrected.authorId() == null
                        && Objects.equals(corrected.context().scopeId(), SCOPE_ID)));
        verify(commentRepository, never()).save(any(IssueComment.class));
    }

    /**
     * Note ids are instance-wide, so a webhook that names an erased author and the note of another issue or merge request
     * blanks nothing: the parent guard runs before any write.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotWithholdTheNoteOfAnotherParent(boolean mergeRequest) {
        when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(true);
        storedParent(mergeRequest);
        Issue other = new Issue();
        other.setId(999L);
        storedNote(other);

        assertThat(process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null)))
                .isNull();

        verify(commentRepository, never()).withhold(anyLong());
        verifyNoInteractions(entityManager, eventPublisher);
    }

    @Test
    void shouldLeaveAStoredNoteAloneWhenItsParentIsMissing() {
        storedParent(false);
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(new IssueComment()));

        var logger = (Logger) LoggerFactory.getLogger(GitLabItemIdentity.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(process(false, event(false, EDITOR_NATIVE_ID, null, null)))
                    .isNull();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        assertThat(appender.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("Skipped GitLab note: reason=missingParent, noteId=" + NOTE_ID);

        verify(commentRepository, never()).save(any(IssueComment.class));
        verifyNoInteractions(eventPublisher);
    }

    /** An erased author's webhook must not blank a stored note with no parent. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldTreatAStoredNoteWithNoParentAsAnotherParentsNote(boolean mergeRequest) {
        when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(true);
        storedParent(mergeRequest);
        storedNote(null);

        assertThat(process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null)))
                .isNull();

        verify(commentRepository, never()).withhold(anyLong());
        verifyNoInteractions(entityManager, eventPublisher);
    }

    /** A note that is withheld already changes nothing and publishes nothing again. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPublishNothingForANoteThatIsWithheldAlready(boolean mergeRequest) {
        when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(true);
        storedNote(storedParent(mergeRequest));
        when(commentRepository.withhold(10L)).thenReturn(0);

        assertThat(process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null)))
                .isNull();

        verify(commentRepository).withhold(10L);
        verifyNoInteractions(entityManager, eventPublisher);
    }

    /**
     * A sync of one parent cannot change the note of another, whatever GitLab says of its author: the parent guard runs
     * before the erased check and before any write.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotTouchASyncedNoteOfAnotherParent(boolean erasedAuthor) {
        Issue parent = syncParent();
        Issue other = new Issue();
        other.setId(999L);
        storedNote(other);
        lenient()
                .when(gitLabUserService.isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(erasedAuthor);

        assertThat(processor.processFromSync(
                        syncNote("gid://gitlab/User/" + AUTHOR_NATIVE_ID),
                        parent,
                        PROVIDER_ID,
                        SCOPE_ID,
                        null,
                        CommentRead.UNCONFIRMED))
                .isNull();

        verify(gitLabUserService, never()).isErased(any(GitLabUserLookup.class), anyLong());
        verify(commentRepository, never()).withhold(anyLong());
        verify(commentRepository, never()).save(any(IssueComment.class));
        verifyNoInteractions(entityManager, eventPublisher);
    }

    /** The sync locks the stored note, then checks the author, then withholds it, as the webhook does (#6206). */
    @Test
    void shouldWithholdAStoredNoteWhenASyncNamesAnErasedAuthor() {
        Issue parent = syncParent();
        IssueComment stored = storedNote(parent);
        var note = syncNote("gid://gitlab/User/" + AUTHOR_NATIVE_ID);
        when(gitLabUserService.isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(true);
        when(commentRepository.withhold(10L)).thenReturn(1);

        assertThat(processor.processFromSync(note, parent, PROVIDER_ID, SCOPE_ID, null, CommentRead.UNCONFIRMED))
                .isNull();

        var order = inOrder(commentRepository, gitLabUserService, entityManager);
        order.verify(gitLabUserService).findOrCreateUser(any(GitLabUserLookup.class), eq(PROVIDER_ID));
        order.verify(commentRepository).findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID);
        order.verify(gitLabUserService).isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID));
        order.verify(commentRepository).withhold(10L);
        order.verify(entityManager).refresh(stored);
        verify(commentRepository, never()).save(any(IssueComment.class));
        verify(eventPublisher)
                .publishEvent(argThat((Object event) -> event instanceof ScmDomainEvent.CommentAuthorCorrected corrected
                        && corrected.commentId() == 10L
                        && corrected.authorId() == null));
    }

    /**
     * An erasure that commits after the first check still stops the write: the processor locks the row, then checks
     * GitLab's author ID again, also when the author resolves to nobody (#6206).
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWriteNothingWhenTheAuthorIsErasedBeforeTheSave(boolean mergeRequest) {
        storedNote(storedParent(mergeRequest));
        when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(false, true);
        when(commentRepository.withhold(10L)).thenReturn(1);

        assertThat(process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null)))
                .isNull();

        var order = inOrder(commentRepository, gitLabUserService);
        order.verify(gitLabUserService).erased(PROVIDER_ID, AUTHOR_NATIVE_ID);
        order.verify(commentRepository).findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID);
        order.verify(gitLabUserService).erased(PROVIDER_ID, AUTHOR_NATIVE_ID);
        order.verify(commentRepository).withhold(10L);
        verify(commentRepository, never()).save(any(IssueComment.class));
    }

    /** A synced note whose author resolves to nobody is still checked by GitLab's author ID (#6206). */
    @Test
    void shouldWriteNothingWhenASyncedNotesAuthorIsErasedBeforeTheSave() {
        Issue parent = syncParent();
        var note = syncNote("gid://gitlab/User/" + AUTHOR_NATIVE_ID);
        when(gitLabUserService.isErased(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(true);

        assertThat(processor.processFromSync(note, parent, PROVIDER_ID, SCOPE_ID, null, CommentRead.UNCONFIRMED))
                .isNull();

        verify(commentRepository, never()).save(any(IssueComment.class));
        assertThat(processor.isErasedAuthor(note, PROVIDER_ID)).isTrue();
    }

    /** The skip names its reason only: no note, user or provider ID (#6206). */
    @Test
    void shouldLogTheSkipWithItsReasonOnly() {
        var logger = (Logger) LoggerFactory.getLogger(BaseGitLabProcessor.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        Level level = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        try {
            when(gitLabUserService.erased(PROVIDER_ID, AUTHOR_NATIVE_ID)).thenReturn(true);

            process(false, event(false, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, PARENT_AUTHOR_NATIVE_ID));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(level);
        }

        // DEBUG, as each sync reads the note again.
        assertThat(appender.list).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(line.getFormattedMessage()).isEqualTo("Skipped note: reason=erasedAuthor");
            assertThat(line.getArgumentArray()).isNullOrEmpty();
            assertThat(line.getKeyValuePairs()).isNullOrEmpty();
        });
    }

    /** The author that GitLab reports is stored when the editor acted and the author has no stored row (#6206). */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheAuthorThatGitLabReportsWhenSomeoneElseEditsANewNote(boolean mergeRequest) {
        storedParent(mergeRequest);
        User author = user(200L, AUTHOR_NATIVE_ID);
        when(gitLabUserService.findOrCreateReportedUser(AUTHOR_NATIVE_ID, PROVIDER_ID))
                .thenReturn(author);
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.empty());
        savesComments();

        IssueComment saved = process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null));

        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isSameAs(author);
        verify(userRepository, never()).findByNativeIdAndProviderId(anyLong(), anyLong());
    }

    /** A note that an earlier release stored under its editor takes GitLab's author on the next webhook (#6206). */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCorrectAStoredEditorWhenAWebhookNamesTheAuthor(boolean mergeRequest) {
        Issue parent = storedParent(mergeRequest);
        IssueComment stored = new IssueComment();
        stored.setId(10L);
        stored.setNativeId(NOTE_ID);
        stored.setIssue(parent);
        stored.setAuthor(user(201L, EDITOR_NATIVE_ID));
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        User author = user(200L, AUTHOR_NATIVE_ID);
        when(gitLabUserService.findOrCreateReportedUser(AUTHOR_NATIVE_ID, PROVIDER_ID))
                .thenReturn(author);
        savesComments();

        IssueComment saved = process(mergeRequest, event(mergeRequest, EDITOR_NATIVE_ID, AUTHOR_NATIVE_ID, null));

        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isSameAs(author);
        verify(eventPublisher).publishEvent(argThat(correctedTo(200L)));
    }

    /** A note that an earlier release stored under its editor takes GitLab's author on the next sync (#6206). */
    @Test
    void shouldCorrectAStoredEditorWhenASyncNamesTheAuthor() {
        Issue parent = syncParent();
        IssueComment stored = new IssueComment();
        stored.setId(10L);
        stored.setNativeId(NOTE_ID);
        stored.setIssue(parent);
        stored.setBody("Original words");
        stored.setAuthor(user(201L, EDITOR_NATIVE_ID));
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        User author = user(200L, AUTHOR_NATIVE_ID);
        when(gitLabUserService.findOrCreateUser(any(GitLabUserLookup.class), eq(PROVIDER_ID)))
                .thenReturn(author);
        savesComments();

        IssueComment saved = processor.processFromSync(
                syncNote("gid://gitlab/User/" + AUTHOR_NATIVE_ID),
                parent,
                PROVIDER_ID,
                SCOPE_ID,
                null,
                CommentRead.UNCONFIRMED);

        assertThat(saved).isNotNull();
        assertThat(saved.getAuthor()).isSameAs(author);
        verify(eventPublisher).publishEvent(argThat(correctedTo(200L)));
    }

    private Issue syncParent() {
        Issue parent = new Issue();
        parent.setId(100L);
        parent.setProviderId(Objects.requireNonNull(context.providerId()));
        parent.setRepository(Objects.requireNonNull(context.repository()));
        when(issueRepository.findById(100L)).thenReturn(Optional.of(parent));
        return parent;
    }

    private static ArgumentMatcher<Object> correctedTo(long authorId) {
        return event -> event instanceof ScmDomainEvent.CommentAuthorCorrected corrected
                && corrected.commentId() == 10L
                && Objects.equals(corrected.authorId(), authorId);
    }

    private static GitLabIssueCommentProcessor.SyncNoteData syncNote(String authorGlobalId) {
        return new GitLabIssueCommentProcessor.SyncNoteData(
                NOTE_ID,
                "Original words",
                null,
                authorGlobalId,
                "author",
                "Author",
                null,
                null,
                false,
                "2026-01-31T18:27:14Z",
                null);
    }

    /** A new note whose commenter acted and wrote it, so their reported profile is stored. */
    private User newNoteByItsCommenter() {
        User commenter = user(200L, AUTHOR_NATIVE_ID);
        when(gitLabUserService.findOrCreateUser(any(GitLabWebhookUser.class), anyLong()))
                .thenReturn(commenter);
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.empty());
        savesComments();
        return commenter;
    }

    /** The parent's author did not act, so they are the stored user with their native ID. */
    private User parentAuthorIsStored() {
        User parentAuthor = user(300L, PARENT_AUTHOR_NATIVE_ID);
        when(userRepository.findByNativeIdAndProviderId(PARENT_AUTHOR_NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(parentAuthor));
        return parentAuthor;
    }

    private Issue storedParent(boolean mergeRequest) {
        if (mergeRequest) {
            PullRequest pullRequest = new PullRequest();
            pullRequest.setId(101L);
            pullRequest.setProviderId(Objects.requireNonNull(context.providerId()));
            pullRequest.setNativeId(334_047L);
            when(pullRequestRepository.findForUpdateByRepositoryIdAndNumber(REPO_ID, MR_IID))
                    .thenReturn(Optional.of(pullRequest));
            return pullRequest;
        }
        Issue issue = new Issue();
        issue.setId(100L);
        issue.setProviderId(Objects.requireNonNull(context.providerId()));
        issue.setNativeId(422_296L);
        when(issueRepository.lockByRepositoryIdAndNumber(REPO_ID, ISSUE_IID)).thenReturn(Optional.of(100L));
        when(issueRepository.findById(100L)).thenReturn(Optional.of(issue));
        return issue;
    }

    /** A stored note of the parent, which the processor locks. */
    private IssueComment storedNote(@Nullable Issue parent) {
        IssueComment stored = new IssueComment();
        stored.setId(10L);
        stored.setNativeId(NOTE_ID);
        stored.setIssue(parent);
        stored.setBody("Original words");
        when(commentRepository.findForUpdateByNativeIdAndProviderId(NOTE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(stored));
        return stored;
    }

    private void savesComments() {
        when(commentRepository.save(any(IssueComment.class))).thenAnswer(invocation -> {
            IssueComment comment = invocation.getArgument(0);
            if (comment.getId() == null) comment.setId(10L);
            return comment;
        });
    }

    private @Nullable IssueComment process(boolean mergeRequest, GitLabNoteEventDTO event) {
        assertThat(event.mergeRequest() != null).isEqualTo(mergeRequest);
        var parent = processor.resolveParent(event, context);
        return parent == null ? null : processor.processNote(event, parent, context);
    }

    private static User user(long id, long nativeId) {
        User user = new User();
        user.setId(id);
        user.setNativeId(nativeId);
        return user;
    }

    private static GitLabNoteEventDTO event(
            boolean mergeRequest, long actorId, @Nullable Long noteAuthorId, @Nullable Long parentAuthorId) {
        return event(mergeRequest, actorId, noteAuthorId, parentAuthorId, "Edited words");
    }

    private static GitLabNoteEventDTO event(
            boolean mergeRequest,
            long actorId,
            @Nullable Long noteAuthorId,
            @Nullable Long parentAuthorId,
            @Nullable String body) {
        var actor = new GitLabWebhookUser(actorId, "actor" + actorId, "Actor", null, null);
        var note = new NoteAttributes(
                NOTE_ID,
                body,
                mergeRequest ? "MergeRequest" : "Issue",
                false,
                false,
                null,
                null,
                "update",
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5#note_" + NOTE_ID,
                "2026-01-31 19:03:37 +0100",
                "2026-02-01 10:00:00 +0100",
                "abc123def456",
                null,
                noteAuthorId,
                mergeRequest ? 334_047L : 422_296L,
                246765L);
        var project = new GitLabWebhookProject(
                246765L,
                "demo-repository",
                "https://gitlab.lrz.de/hephaestustest/demo-repository",
                "hephaestustest/demo-repository");
        if (mergeRequest) {
            var parent = new EmbeddedMergeRequest(
                    334_047L,
                    MR_IID,
                    "Implement OAuth authentication",
                    "This MR implements OAuth2 authentication.",
                    "opened",
                    false,
                    "feature/oauth",
                    "main",
                    "https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2",
                    "2026-01-31 19:03:54 +0100",
                    "2026-01-31 19:03:56 +0100",
                    null,
                    parentAuthorId,
                    246765L,
                    null);
            return new GitLabNoteEventDTO("note", "note", actor, project, note, null, parent);
        }
        var parent = new EmbeddedIssue(
                422_296L,
                ISSUE_IID,
                "Feature: Add user authentication",
                "Implement OAuth2 authentication flow",
                "opened",
                false,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5",
                "2026-01-31 19:03:35 +0100",
                "2026-01-31 19:03:35 +0100",
                parentAuthorId,
                246765L);
        return new GitLabNoteEventDTO("note", "note", actor, project, note, parent, null);
    }
}
