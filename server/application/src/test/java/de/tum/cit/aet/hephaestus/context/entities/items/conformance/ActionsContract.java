package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * A declared action works and can be taken back. Each tool that declares actions runs this against its own provider
 * script, so an action that only stands in the declaration fails.
 */
public interface ActionsContract {
    IntegrationKind kind();

    /**
     * Where the contract acts in the script of the tool.
     *
     * @param version the version of the item that the author of an action saw
     * @param item the item, outside each thread
     * @param place the part of the item that a comment is about
     * @param thread a thread that the account of the connection started, if the tool can resolve a thread
     * @param message the first message of that thread
     * @param person who allowed direct messages, or empty for a tool that declares none
     */
    record Ground(
            Requests.ConnectionClient client,
            List<Act<?>> actions,
            String version,
            ActionInput.Address item,
            String place,
            ActionInput.Address thread,
            ActionHandler.Location message,
            Optional<ActionInput.DirectMessage> person) {}

    Ground ground();

    /** What the account of the connection shows in the tool now: its messages, its reactions and what it resolved. */
    List<String> shown();

    @Test
    default void shouldPerformEachDeclaredActionAndTakeItBack() {
        var ground = ground();
        var walk = new Walk(this, ground);
        var declared = EnumSet.noneOf(Operation.class);
        ground.actions().forEach(act -> declared.add(act.operation()));
        assertThat(declared.contains(Operation.REOPEN))
                .as("a thread that the tool can resolve, it can also reopen")
                .isEqualTo(declared.contains(Operation.RESOLVE));
        assertThat(declared.contains(Operation.DIRECT_MESSAGE))
                .as("a person for the direct message")
                .isEqualTo(ground.person().isPresent());

        var before = shown();
        ground.actions().stream()
                .filter(act -> act.operation() != Operation.DIRECT_MESSAGE)
                .sorted(Comparator.comparing(Act::operation))
                .forEach(walk::performAndTakeBack);
        assertThat(shown()).as("nothing stays").isEqualTo(before);

        // A direct message has no undo.
        ground.actions().stream()
                .filter(act -> act.operation() == Operation.DIRECT_MESSAGE)
                .forEach(act -> walk.perform(act, ground.person().orElseThrow()));
    }

    /** Sends each action as the outbox does, and keeps the receipts that an edit and an undo need. */
    final class Walk {
        private final ActionsContract tool;
        private final Ground ground;
        private final Integration.State seen;
        private final Map<String, ActionDispatcher.Recorded> receipts = new HashMap<>();
        private final ActionDispatcher dispatcher;

        private Walk(ActionsContract tool, Ground ground) {
            this.tool = tool;
            this.ground = ground;
            seen = new Integration.State(new ProviderVersion(ground.version()), "readers", "message", "open");
            dispatcher = new ActionDispatcher(ground.actions(), key -> Optional.ofNullable(receipts.get(key)));
        }

        private void performAndTakeBack(Act<?> act) {
            switch (act.operation()) {
                case COMMENT -> takeBack(act, perform(act, comment()));
                case REPLY -> {
                    takeBack(act, perform(act, reply(ActionInput.Reach.THREAD)));
                    for (var reach : act.usage().reach()) takeBack(act, perform(act, reply(reach)));
                }
                case REACT ->
                    takeBack(act, perform(act, new ActionInput.React(ground.thread(), ground.message(), "eyes")));
                case EDIT -> edit(act, (ActionHandler.Edit<?>) act.binding());
                // The reopen comes next, and it refuses a thread that is open.
                case RESOLVE -> perform(act, new ActionInput.Resolve(ground.thread()));
                case REOPEN -> perform(act, new ActionInput.Reopen(ground.thread()));
                case DIRECT_MESSAGE, ANNOUNCE ->
                    throw new AssertionError("Say here how a tool performs " + act.operation());
            }
        }

        private ActionInput comment() {
            return new ActionInput.Comment(ground.item(), Optional.of(ground.place()), "Explain the limit.");
        }

        private ActionInput reply(ActionInput.Reach reach) {
            return new ActionInput.Reply(ground.thread(), "The limit moved.", Optional.empty(), reach);
        }

        /** An edit corrects each action that the tool says it covers. */
        private void edit(Act<?> act, ActionHandler.Edit<?> binding) {
            for (var covered : binding.coveredBy()) {
                var original = dispatcher.declaration(covered.name());
                var input = original.operation() == Operation.COMMENT ? comment() : reply(ActionInput.Reach.THREAD);
                String key = perform(original, input);
                var written = receipt(key).result();
                String edited = perform(
                        act,
                        new ActionInput.Edit(
                                input.address(), key, written.locations().getFirst(), "The limit did not move."));
                assertThat(receipt(edited).result())
                        .as("the edit of a %s stays in place", covered.name())
                        .isEqualTo(written);
                takeBack(original, key);
            }
        }

        private String perform(Act<?> act, ActionInput input) {
            var target = act.target(input, seen);
            String key = "delivery-" + receipts.size();
            var performed = perform(act, key, target);
            receipts.put(
                    key,
                    new ActionDispatcher.Recorded(
                            ground.client().principal(),
                            act.binding().name(),
                            key,
                            target.item(),
                            target.thread(),
                            performed));
            return key;
        }

        private void perform(Act<?> act, ActionInput.DirectMessage message) {
            perform(act, "direct", message);
        }

        private ActionHandler.Performed perform(Act<?> act, String key, ActionHandler.Destination target) {
            var before = tool.shown();
            var result = dispatcher.perform(action(act, key, target), ground.client(), operation -> {});
            assertThat(result).as("%s is performed", act.binding().name()).isInstanceOf(ActionHandler.Performed.class);
            assertThat(tool.shown())
                    .as("the tool shows %s", act.binding().name())
                    .isNotEqualTo(before);
            return (ActionHandler.Performed) result;
        }

        private void takeBack(Act<?> act, String key) {
            var receipt = receipt(key);
            var address = new ActionInput.Address(receipt.item(), receipt.thread());
            var target = act.target(new ActionInput.Remove(address, key), seen);
            var before = tool.shown();
            assertThat(dispatcher.undo(action(act, key, target), ground.client(), operation -> {}))
                    .as("%s is taken back", act.binding().name())
                    .isEqualTo(ActionHandler.UndoResult.UNDONE);
            assertThat(tool.shown())
                    .as("the tool no longer shows %s", act.binding().name())
                    .isNotEqualTo(before);
            var without = tool.shown();
            assertThat(dispatcher.undo(action(act, key, target), ground.client(), operation -> {}))
                    .as("%s that is gone counts as taken back", act.binding().name())
                    .isEqualTo(ActionHandler.UndoResult.UNDONE);
            assertThat(tool.shown()).isEqualTo(without);
        }

        private UnconfirmedAction<ActionHandler.Destination> action(
                Act<?> act, String key, ActionHandler.Destination target) {
            return new UnconfirmedAction<>(
                    ground.client().principal(), act.binding().name(), key, "marker-" + key, target);
        }

        private ActionDispatcher.Recorded receipt(String key) {
            return Optional.ofNullable(receipts.get(key)).orElseThrow();
        }
    }
}
