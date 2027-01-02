package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.AuthorRemovals.Shown;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackPlanDTO.Removal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** The author of a change wants a comment of Hephaestus off it. */
class AuthorRemovalsIntegrationTest extends AbstractToolCommentIntegrationTest {
    @Autowired
    private AuthorRemovals removals;

    @BeforeEach
    void allowSends() {
        SilentModeRows.turnOff(fixtureSql);
    }

    @ParameterizedTest
    @ValueSource(strings = {ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST})
    void shouldRemoveTheCommentOnceWhenItsAuthorAsks(String kind) {
        var entry = commentOn(new ItemKind(kind));
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.AVAILABLE)));

        ask("w1");
        ask("w1");
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.ASKED)));

        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.REMOVED)));
        assertThat(entry(entry)).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, true);

        ask("w1");
        assertThat(toolRemoves(new ActionResult.Done(null)))
                .as("nothing is left to remove")
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST})
    void shouldTryAgainAfterTheToolRefused(String kind) {
        var entry = commentOn(new ItemKind(kind));
        ask("w1");
        assertThat(toolRemoves(new ActionResult.Failed(ActionStopReason.REJECTED)))
                .isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.FAILED)));
        assertThat(entry(entry).tookBack()).isFalse();

        ask("w1");
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.ASKED)));
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.REMOVED)));
    }

    /** The card of the second thing knows only the edit that told it. */
    @Test
    void shouldRemoveTheWholeCommentWhenTheAuthorNamesAnEditOfIt() {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        var second = found("review-2", "B");
        decide("w2", second);
        sends.receipt(ws, item, "w2", COMMENT, List.of());

        ask("w2");

        var asked = new Shown("w1", Removal.ASKED);
        assertThat(shown()).isEqualTo(Map.of(entry, asked, second, asked));
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(List.of(entry(entry), entry(second))).allMatch(Entry::tookBack);
    }

    @Test
    void shouldSayThatTheRemovalWaitsWhileHephaestusSendsNothing() {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        SilentModeRows.turnOn(fixtureSql);

        ask("w1");

        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.HELD)));
        SilentModeRows.turnOff(fixtureSql);
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.ASKED)));
    }

    /** The backup cannot say whether the removal ran after it was taken, so the tool is asked first. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveTheCommentOnceAfterARestore(boolean gone) {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        ask("w1");
        var held = ActionTestSupport.raiseBarrier(context);
        assertThat(holdsTheTool()).isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.HELD)));

        ActionTestSupport.liftBarrier(context, held, gone ? new CheckResult.Found(null) : new CheckResult.Absent());
        ask("w1");

        assertThat(toolRemoves(new ActionResult.Done(null))).isEqualTo(!gone);
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.REMOVED)));
        ask("w1");
        assertThat(toolRemoves(new ActionResult.Done(null))).isFalse();
    }

    @Test
    void shouldNotKnowASendThatWroteNoComment() {
        commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));

        assertThatThrownBy(() -> ask("w9")).isInstanceOf(EntityNotFoundException.class);

        assertThat(toolRemoves(new ActionResult.Done(null))).isFalse();
    }

    private Map<?, Shown> shown() {
        return removals.shown(ws, item);
    }

    private void ask(String key) {
        transactions.executeWithoutResult(_ -> removals.ask(ws, item, key));
    }
}
