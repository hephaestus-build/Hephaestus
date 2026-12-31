package de.tum.cit.aet.hephaestus.work.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class IssueDetailsTest extends BaseUnitTest {
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
    private static final IdentityProviderLookup.Provider GITLAB =
            new IdentityProviderLookup.Provider(8, IdentityProviderType.GITLAB, "https://gitlab.example.test");
    private final IssueRepository issues = mock(IssueRepository.class);
    private final IssueCommentRepository comments = mock(IssueCommentRepository.class);
    private final DeliveredIssueCommentLookup deliveries = mock(DeliveredIssueCommentLookup.class);
    private final IssueContentSource content = mock(IssueContentSource.class);
    private final ScmCaptureConsent consent = mock(ScmCaptureConsent.class);
    private final ClasspathSourceCatalogRegistry catalog = mock(ClasspathSourceCatalogRegistry.class);
    private final IssueDetails details = new IssueDetails(issues, comments, deliveries, content, consent, catalog);
    private final Issue issue = new Issue();
    private final User ada = user(55);
    private final User declined = user(56);

    @BeforeEach
    void setUp() {
        issue.setId(3L);
        issue.setAuthor(ada);
        issue.setSubIssuesTotal(3);
        issue.setSubIssuesCompleted(1);
        issue.setDiscussionUnstoredNotes(Issue.UnstoredNotes.NONE);
        lenient()
                .when(catalog.isSourceUsePermitted(IssueContentSource.COMMENTS, PURPOSE))
                .thenReturn(true);
        lenient().when(content.commentsComplete(issue)).thenReturn(true);
        lenient().when(consent.mayRead(ada, GITLAB)).thenReturn(true);
    }

    @Test
    void leavesOutWhatMayNotBeReadAndSaysHowMuch() {
        when(deliveries.findForIssue(3, ScmItemEvents.ISSUE)).thenReturn(Set.of(14L));
        when(comments.findRecentByIssueIdWithAuthor(eq(3L), any()))
                .thenReturn(List.of(
                        comment(14, ada, "Feedback that Hephaestus sent"),
                        comment(13, declined, "Private words"),
                        comment(12, ada, "/hephaestus review"),
                        comment(11, ada, "The export works now."),
                        comment(10, ada, " ")));

        var said = Objects.requireNonNull(
                details.read(issue, GITLAB, IntegrationKind.GITLAB, PURPOSE).said());

        assertThat(said.general()).singleElement().satisfies(comment -> {
            assertThat(comment.body()).isEqualTo("The export works now.");
            assertThat(comment.byAuthor()).isTrue();
            assertThat(comment.writer()).isEqualTo(new PersonIdentity(8, "55", null));
        });
        assertThat(said.gaps().discussion()).containsExactly("1 comment that Hephaestus may not read");
    }

    @Test
    void saysThatCommentsAreMissingUntilTheProviderReturnedThem() {
        when(content.commentsComplete(issue)).thenReturn(false);
        assertThat(gaps()).containsExactly("Comments that GitLab has not yet returned to Hephaestus");
        when(content.commentsComplete(issue)).thenReturn(true);
        assertThat(gaps()).isEmpty();
        issue.setDiscussionUnstoredNotes(Issue.UnstoredNotes.INTERNAL);
        assertThat(gaps()).containsExactly("Internal notes that Hephaestus may not read");
        issue.setDiscussionUnstoredNotes(null);
        assertThat(gaps()).containsExactly("Comments that GitLab has not yet returned to Hephaestus");
    }

    @Test
    void doesNotCallCommentsEmptyThatThePurposeMayNotRead() {
        when(catalog.isSourceUsePermitted(IssueContentSource.COMMENTS, PURPOSE)).thenReturn(false);
        assertThat(details.read(issue, GITLAB, IntegrationKind.GITLAB, PURPOSE).said())
                .isNull();
    }

    @Test
    void tellsWhyTheIssueWasClosedAndHowManySubIssuesItHas() {
        issue.setStateReason(Issue.StateReason.NOT_PLANNED);
        var record = JsonMapper.builder().build().createObjectNode();
        details.read(issue, GITLAB, IntegrationKind.GITLAB, PURPOSE).describe(record);
        assertThat(record.path("state_reason").asString()).isEqualTo("NOT_PLANNED");
        assertThat(record.path("sub_issues_total").asInt()).isEqualTo(3);
        assertThat(record.path("sub_issues_completed").asInt()).isEqualTo(1);
    }

    private List<String> gaps() {
        return Objects.requireNonNull(details.read(issue, GITLAB, IntegrationKind.GITLAB, PURPOSE)
                        .said())
                .gaps()
                .discussion();
    }

    private static IssueComment comment(long nativeId, User author, String body) {
        var comment = new IssueComment();
        comment.setNativeId(nativeId);
        comment.setAuthor(author);
        comment.setBody(body);
        comment.setCreatedAt(Instant.parse("2026-03-01T10:00:00Z").plusSeconds(nativeId));
        return comment;
    }

    private static User user(long nativeId) {
        var user = new User();
        user.setId(nativeId);
        user.setNativeId(nativeId);
        user.setProviderId(8L);
        user.setLogin("person-" + nativeId);
        return user;
    }
}
