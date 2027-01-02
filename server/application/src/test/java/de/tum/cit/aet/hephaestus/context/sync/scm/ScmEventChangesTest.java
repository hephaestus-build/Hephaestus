package de.tum.cit.aet.hephaestus.context.sync.scm;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side.NEW;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side.OLD;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.person;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.unknown;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.value;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload.IssueData;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload.PullRequestData;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ScmEventChangesTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-03-04T05:06:07Z");
    private static final EventContext CONTEXT = EventContext.forSync(1L, null, IdentityProviderType.GITHUB, AT);
    private final PullRequestData pull = mock(PullRequestData.class);

    @Test
    void namesTheHeadsOfAPushAndNeverATimeInPlaceOfAHead() {
        String before = "a".repeat(40);
        String after = "b".repeat(40);
        assertThat(pushed(ScmEventIdentity.push(7, before, after)))
                .containsExactly(value("head", OLD, before), value("head", NEW, after));
        for (var unnamed : new @Nullable String[] {null, AT.toString()})
            assertThat(pushed(ScmEventIdentity.push(7, unnamed, after)))
                    .containsExactly(unknown("head", OLD), value("head", NEW, after));
        assertThat(pushed(null)).containsExactly(unknown("head", OLD), unknown("head", NEW));
    }

    private List<ItemEventChange> pushed(@Nullable String key) {
        return ScmEventChanges.of(new ScmDomainEvent.PullRequestSynchronized(pull, CONTEXT.withSourceKey(key)));
    }

    @Test
    void namesThePersonWhoWasAskedAndNoTeam() {
        assertThat(ScmEventChanges.of(new ScmDomainEvent.PullRequestReviewRequested(pull, 5L, AT, CONTEXT)))
                .containsExactly(person("reviewer", NEW, 5));
        assertThat(ScmEventChanges.of(new ScmDomainEvent.PullRequestReviewRequestRemoved(pull, 5L, CONTEXT)))
                .containsExactly(person("reviewer", OLD, 5));
        assertThat(ScmEventChanges.of(new ScmDomainEvent.PullRequestReviewRequested(pull, null, AT, CONTEXT)))
                .containsExactly(unknown("team", NEW));
    }

    @Test
    void saysThatATextChangedWithoutItsWords() {
        assertThat(ScmEventChanges.of(new ScmDomainEvent.PullRequestUpdated(
                        pull, Set.of("body", "additions", ScmItemEvents.CLOSING_ISSUES_FIELD), CONTEXT)))
                .containsExactly(
                        unknown("description", OLD), unknown("description", NEW),
                        unknown("closes", OLD), unknown("closes", NEW));
    }

    @Test
    void comparesAnIssueWithWhatWasStoredBefore() {
        var before = issue(StoredWork.State.OPEN, "1.0", List.of("bug", "ui"), List.of(5L));
        var now = issue(StoredWork.State.CLOSED, null, List.of("ui", "api"), List.of(6L));
        var event = new ScmDomainEvent.IssueUpdated(
                now, Set.of("state", "milestone", "relationships", "issueType", "commentsCount"), CONTEXT);

        assertThat(ScmEventChanges.of(event.since(before)))
                .containsExactly(
                        value("state", OLD, "OPEN"),
                        value("state", NEW, "CLOSED"),
                        value("milestone", OLD, "1.0"),
                        value("label", OLD, "bug"),
                        value("label", NEW, "api"),
                        person("assignee", OLD, 5),
                        person("assignee", NEW, 6));
        assertThat(ScmEventChanges.of(event))
                .as("without the stored issue, the old side is not known")
                .containsExactly(
                        unknown("state", OLD),
                        value("state", NEW, "CLOSED"),
                        unknown("type", OLD),
                        unknown("milestone", OLD));
    }

    private static IssueData issue(
            StoredWork.State state, @Nullable String milestone, List<String> labels, List<Long> assignees) {
        var issue = mock(IssueData.class);
        when(issue.state()).thenReturn(state);
        when(issue.milestone()).thenReturn(milestone);
        when(issue.labels()).thenReturn(labels);
        when(issue.assigneeIds()).thenReturn(assignees);
        return issue;
    }
}
