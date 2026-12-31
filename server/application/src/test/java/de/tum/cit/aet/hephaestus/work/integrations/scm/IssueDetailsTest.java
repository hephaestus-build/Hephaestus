package de.tum.cit.aet.hephaestus.work.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class IssueDetailsTest extends BaseUnitTest {
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
    private static final IdentityProviderLookup.Provider GITLAB =
            new IdentityProviderLookup.Provider(8, IdentityProviderType.GITLAB, "https://gitlab.example.test");
    private final StoredWorkReader stored = mock();
    private final DeliveredIssueCommentLookup deliveries = mock(DeliveredIssueCommentLookup.class);
    private final ScmCaptureConsent consent = mock(ScmCaptureConsent.class);
    private final ClasspathSourceCatalogRegistry catalog = mock(ClasspathSourceCatalogRegistry.class);
    private final IssueDetails details = new IssueDetails(stored, deliveries, consent, catalog);
    private final StoredIssue issue = mock();
    private final StoredWork work = mock();
    private final User ada = user(55);
    private final User declined = user(56);

    @BeforeEach
    void setUp() {
        lenient().when(issue.work()).thenReturn(work);
        lenient().when(work.id()).thenReturn(3L);
        lenient().when(work.author()).thenReturn(ada);
        lenient().when(issue.children()).thenReturn(new StoredIssue.Children(3, 1, "provider"));
        lenient()
                .when(catalog.isSourceUsePermitted(IssueContentSource.COMMENTS, PURPOSE))
                .thenReturn(true);
        lenient().when(stored.discussion(3)).thenReturn(Optional.of(StoredDiscussion.WHOLE));
        lenient().when(consent.mayRead(ada, GITLAB)).thenReturn(true);
    }

    @Test
    void leavesOutWhatMayNotBeReadAndSaysHowMuch() {
        when(deliveries.findForIssue(3, ScmItemEvents.ISSUE)).thenReturn(Set.of(14L));
        when(stored.messages(3))
                .thenReturn(List.of(
                        comment(14, ada, "Feedback that Hephaestus sent"),
                        comment(13, declined, "Private words"),
                        comment(12, ada, "/hephaestus review"),
                        comment(11, ada, "The export works now."),
                        comment(10, ada, " ")));

        var said = Objects.requireNonNull(
                details.read(issue, GITLAB, PURPOSE).said());

        assertThat(said.general()).singleElement().satisfies(comment -> {
            assertThat(comment.body()).isEqualTo("The export works now.");
            assertThat(comment.byAuthor()).isTrue();
            assertThat(comment.writer()).isEqualTo(new PersonIdentity(8, "55", null));
        });
        assertThat(said.gaps().discussion()).containsExactly("1 comment that Hephaestus may not read");
    }

    @Test
    void saysThatCommentsAreMissingUntilTheProviderReturnedThem() {
        when(stored.discussion(3)).thenReturn(Optional.of(new StoredDiscussion("PARTIAL_MORE_PAGES", true)));
        assertThat(gaps()).containsExactly("Comments that GitLab has not yet returned to Hephaestus");
        when(stored.discussion(3)).thenReturn(Optional.of(StoredDiscussion.WHOLE));
        assertThat(gaps()).isEmpty();
        when(stored.discussion(3)).thenReturn(Optional.of(new StoredDiscussion("INTERNAL_NOTE", false)));
        assertThat(gaps()).containsExactly("Internal notes that Hephaestus may not read");
        when(stored.discussion(3)).thenReturn(Optional.of(new StoredDiscussion("DISCUSSION_NOT_READ_WHOLE", true)));
        assertThat(gaps()).containsExactly("Comments that GitLab has not yet returned to Hephaestus");
    }

    @Test
    void doesNotCallCommentsEmptyThatThePurposeMayNotRead() {
        when(catalog.isSourceUsePermitted(IssueContentSource.COMMENTS, PURPOSE)).thenReturn(false);
        assertThat(details.read(issue, GITLAB, PURPOSE).said())
                .isNull();
    }

    @Test
    void tellsWhyTheIssueWasClosedAndHowManySubIssuesItHas() {
        when(issue.stateReason()).thenReturn("NOT_PLANNED");
        var record = JsonMapper.builder().build().createObjectNode();
        details.read(issue, GITLAB, PURPOSE).describe(record);
        assertThat(record.path("state_reason").asString()).isEqualTo("NOT_PLANNED");
        assertThat(record.path("sub_issues_total").asInt()).isEqualTo(3);
        assertThat(record.path("sub_issues_completed").asInt()).isEqualTo(1);
    }

    private List<String> gaps() {
        return Objects.requireNonNull(details.read(issue, GITLAB, PURPOSE)
                        .said())
                .gaps()
                .discussion();
    }

    private static StoredMessage comment(long nativeId, User author, String body) {
        return new StoredMessage(nativeId, author, body, false, Instant.parse("2026-03-01T10:00:00Z").plusSeconds(nativeId), null);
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
