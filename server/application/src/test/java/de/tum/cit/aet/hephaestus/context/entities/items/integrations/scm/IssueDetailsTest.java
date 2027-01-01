package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.context.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class IssueDetailsTest extends BaseUnitTest {
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");
    private static final IdentityProviderLookup.Provider GITLAB =
            new IdentityProviderLookup.Provider(8, IdentityProviderType.GITLAB, "https://gitlab.example.test");
    private final StoredWorkReader stored = mock(StoredWorkReader.class);
    private final DeliveredIssueCommentLookup deliveries = mock(DeliveredIssueCommentLookup.class);
    private final ScmCaptureConsent consent = mock(ScmCaptureConsent.class);
    private final ItemDescriptorRegistry catalog = mock(ItemDescriptorRegistry.class);
    private final IssueDetails details = new IssueDetails(stored, deliveries, consent, catalog);
    private final ProviderUser ada = user(55);
    private final StoredIssue issue = issue(ada);
    private final ProviderUser declined = user(56);

    @BeforeEach
    void setUp() {
        lenient()
                .when(catalog.isSourceUsePermitted(IssueContentSource.COMMENTS, PURPOSE))
                .thenReturn(true);
        lenient().when(stored.discussion(3)).thenReturn(Optional.of(StoredDiscussion.WHOLE));
        lenient().when(consent.mayRead(ada, GITLAB)).thenReturn(true);
    }

    @Test
    void leavesOutWhatMayNotBeReadAndSaysHowMuch() {
        when(deliveries.findForIssue(7, 3)).thenReturn(Set.of(14L));
        when(stored.messages(3))
                .thenReturn(List.of(
                        comment(14, ada, "Feedback that Hephaestus sent"),
                        comment(13, declined, "Private words"),
                        comment(12, ada, "/hephaestus review"),
                        comment(11, ada, "The export works now."),
                        comment(10, ada, " "),
                        new StoredMessage(9, null, null, true, NOW, null)));

        var said =
                Objects.requireNonNull(details.read(7, issue, GITLAB, PURPOSE).said());

        assertThat(said.general()).singleElement().satisfies(comment -> {
            assertThat(comment.body()).isEqualTo("The export works now.");
            assertThat(comment.byAuthor()).isTrue();
            assertThat(comment.writer()).isEqualTo(new PersonIdentity(8, "55", null));
        });
        assertThat(said.gaps().discussion()).containsExactly("2 comments that Hephaestus may not read");
    }

    @Test
    void saysThatCommentsAreMissingUntilTheProviderReturnedThem() {
        assertThat(gaps()).isEmpty();
        limit(ScmCapturedWork.COMMENT_COUNT_UNKNOWN);
        assertThat(gaps()).containsExactly("Comments that GitLab has not yet returned to Hephaestus");
        limit(ScmDiscussionSource.Outcome.INTERNAL_NOTE.name());
        assertThat(gaps()).containsExactly("Internal notes that Hephaestus may not read");
        limit(ScmDiscussionSource.Outcome.NOTE_NOT_STORED.name());
        assertThat(gaps()).containsExactly("Comments that Hephaestus could not store");
        when(stored.discussion(3)).thenReturn(Optional.empty());
        assertThat(gaps()).containsExactly("Comments that GitLab has not yet returned to Hephaestus");
    }

    private void limit(String limitation) {
        when(stored.discussion(3)).thenReturn(Optional.of(new StoredDiscussion(limitation, true)));
    }

    @Test
    void doesNotCallCommentsEmptyThatThePurposeMayNotRead() {
        when(catalog.isSourceUsePermitted(IssueContentSource.COMMENTS, PURPOSE)).thenReturn(false);
        assertThat(details.read(7, issue, GITLAB, PURPOSE).said()).isNull();
    }

    @Test
    void tellsWhyTheIssueWasClosedAndHowManySubIssuesItHas() {
        var record = JsonMapper.builder().build().createObjectNode();
        details.read(7, issue, GITLAB, PURPOSE).describe(record);
        assertThat(record.path("state_reason").asString()).isEqualTo("NOT_PLANNED");
        assertThat(record.path("sub_issues_total").asInt()).isEqualTo(3);
        assertThat(record.path("sub_issues_completed").asInt()).isEqualTo(1);
    }

    private List<String> gaps() {
        return Objects.requireNonNull(details.read(7, issue, GITLAB, PURPOSE).said())
                .gaps()
                .discussion();
    }

    private static StoredIssue issue(@Nullable ProviderUser author) {
        var repository = new StoredRepository(2, 8, 5, "atlas/maps", null, null);
        var work = new StoredWork(
                3,
                4L,
                repository,
                1,
                null,
                "Title",
                null,
                StoredWork.State.CLOSED,
                author,
                List.of(),
                List.of(),
                null,
                false,
                NOW,
                NOW,
                NOW,
                null,
                NOW);
        return new StoredIssue(work, "NOT_PLANNED", null, false, new StoredIssue.Children(3, 1, "provider"));
    }

    private static StoredMessage comment(long nativeId, ProviderUser author, String body) {
        return new StoredMessage(nativeId, author, body, false, NOW.plusSeconds(nativeId), null);
    }

    private static ProviderUser user(long nativeId) {
        var user = new ProviderUser();
        user.setId(nativeId);
        user.setNativeId(nativeId);
        user.setServerId(8L);
        user.setLogin("person-" + nativeId);
        return user;
    }
}
