package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommentLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What an administrator reads about a comment that the erasure of a person leaves in the tool. */
class SendPlacesTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final String URL = "https://github.com/a/b/pull/7";

    private final WorkItems work = mock(WorkItems.class);
    private final RegisteredItemLabels labels = mock(RegisteredItemLabels.class);
    private final CommentLinks links = mock(CommentLinks.class);
    private final SendPlaces places = new SendPlaces(work, labels, links, mock(OwnerScope.class));

    @Test
    void shouldLinkTheCommentThatIsThere() {
        onGitHub();
        when(links.link(IntegrationKind.GITHUB, URL, "issue:1")).thenReturn(URL + "#issuecomment-1");

        assertThat(places.of(WS, ITEM, "w1", Intent.Kind.TELL, Intent.State.CONFIRMED, "issue:1"))
                .contains(new ExternalDelivery(WS, URL + "#issuecomment-1"));
    }

    @Test
    void shouldLinkTheWorkWhenTheToolHasNoAddressForOneComment() {
        onGitHub();

        assertThat(places.of(WS, ITEM, "w1", Intent.Kind.TELL, Intent.State.CONFIRMED, "issue:1"))
                .contains(new ExternalDelivery(WS, URL));
    }

    @Test
    void shouldNameTheCommentWhenTheWorkHasNoAddressAnyMore() {

        assertThat(places.of(WS, ITEM, "w1", Intent.Kind.TELL, Intent.State.CONFIRMED, "issue:1"))
                .contains(new ExternalDelivery(WS, "issue:1"));
    }

    @ParameterizedTest
    @EnumSource(
            value = Intent.State.class,
            names = {"ATTEMPTING", "UNCERTAIN"})
    void shouldSayThatACommentMayBeThereWhileNobodyKnows(Intent.State outcome) {
        onGitHub();

        assertThat(places.of(WS, ITEM, "w1", Intent.Kind.TELL, outcome, null))
                .contains(new ExternalDelivery(WS, "feedback-copy:w1?on=" + URL));
    }

    @ParameterizedTest
    @EnumSource(
            value = Intent.State.class,
            names = {"SAVED", "FAILED", "NOT_ATTEMPTED"})
    void shouldListNothingWhenTheToolHasNothing(Intent.State outcome) {

        assertThat(places.of(WS, ITEM, "w1", Intent.Kind.TELL, outcome, null)).isEmpty();
    }

    @Test
    void shouldNotListARemovalAsAnotherComment() {
        assertThat(places.of(WS, ITEM, "undo", Intent.Kind.TAKE_BACK, Intent.State.CONFIRMED, "issue:1"))
                .isEmpty();
    }

    private void onGitHub() {
        lenient()
                .when(work.items(WS, Set.of(ITEM)))
                .thenReturn(List.of(new WorkItems.Stored(ITEM, "github.pull_request", null, null, null, null)));
        lenient()
                .when(labels.labels(eq(WS), any()))
                .thenReturn(Map.of(
                        ITEM,
                        new ItemLabel(ITEM, "#7", "Upload", "pull request", 7, "a/b", URL, IntegrationKind.GITHUB)));
    }
}
