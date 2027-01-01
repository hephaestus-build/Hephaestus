package de.tum.cit.aet.hephaestus.context.commands.declared;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/**
 * Carries out one {@link ActionDeclaration} of one tool that a session proposes. The outbox calls it: it saves the
 * intent before {@link #perform}, sends one action once and settles the outcome. A performer therefore only talks to
 * its tool. It stores nothing, and it never repeats a call on its own.
 */
public interface ActionPerformer {
    /**
     * What the tool allows the account on this target now. Hephaestus asks before it offers the action and again before
     * it acts. The answer comes from the tool or from what the integration stores about it, and it changes nothing.
     */
    Allowed allowed(Target target, ActionDeclaration.Account as);

    /** The one write. An answer that did not arrive is {@link Performed.Unknown}, never a second call. */
    Performed perform(Call call);

    /**
     * The same write for an action that prepares its texts where nobody sees them and then publishes them all at once.
     *
     * @param mayPublish asked right before the call that publishes. On false the performer publishes nothing
     */
    default Performed perform(Call call, BooleanSupplier mayPublish) {
        return perform(call);
    }

    /**
     * Whether the action is in the tool, by its marker or its state as the declaration says. Only a complete read
     * answers {@link Found.Absent}. A declaration with {@link ActionDeclaration.Proof.None} is never asked.
     */
    Found find(Call call);

    /**
     * The work or place of an action.
     *
     * @param connectionId the connection of the workspace to the tool
     * @param kind the kind of the work or place, as its declaration names it
     * @param item the key of the work or place, as the integration names it. It is an id of the tool, stable for the life
     *     of the work. It is stored, so it holds no path and no name: either can name a person
     */
    record Target(long workspaceId, long connectionId, String kind, String item) {
        public Target {
            if (workspaceId <= 0 || connectionId <= 0 || kind.isBlank() || item.isBlank())
                throw new IllegalArgumentException("Invalid action target");
        }
    }

    /**
     * One action to carry out.
     *
     * @param key the key of the action. A text that the action writes carries it, where the tool can hold it, so that
     *     {@link #find} recognizes the text
     * @param personAccountId the person who acts with their own access; null when the app acts
     * @param inputs the declared inputs by name. The value of an {@link ActionDeclaration.Input.Type#OWN} input is the
     *     native id that the tool gave the earlier action
     * @param records the signed provenance record of each text: of a text input under the name of the input, of a note
     *     under {@link #note}
     */
    record Call(
            Target target,
            String key,
            ActionDeclaration.Account as,
            @Nullable Long personAccountId,
            Map<String, String> inputs,
            Map<String, String> records) {
        public Call {
            Objects.requireNonNull(target);
            Objects.requireNonNull(as);
            inputs = Map.copyOf(inputs);
            records = Map.copyOf(records);
            if (key.isBlank()) throw new IllegalArgumentException("An action needs its key");
            if ((as == ActionDeclaration.Account.PERSON) != (personAccountId != null))
                throw new IllegalArgumentException("Exactly an action of a person names the person");
        }

        public String input(String name) {
            return Objects.requireNonNull(inputs.get(name), name);
        }

        /** The value of an input that a call can leave out. */
        public @Nullable String optional(String name) {
            return inputs.get(name);
        }

        /** The name of the record of one note, counted from zero. */
        public static String note(String input, int number) {
            return input + "." + number;
        }

        /** The signed record of a text; null when the action has none for it. */
        public @Nullable String record(String text) {
            return records.get(text);
        }
    }

    sealed interface Allowed {
        Allowed YES = new Yes();

        record Yes() implements Allowed {}

        /** @param reason why not, in one sentence that names no secret */
        record No(String reason) implements Allowed {}
    }

    sealed interface Performed {
        /**
         * The tool confirmed the action.
         *
         * @param nativeId how the tool names what the action wrote; {@link NativeParts#nativeId} for several texts
         */
        record Done(String nativeId) implements Performed {}

        /** The tool refused, and it changed nothing. */
        record Refused(String reason) implements Performed {}

        /** The action no longer fits the work, so the performer sent nothing. */
        record NotWanted(String reason) implements Performed {}

        /** The tool holds nothing of this try, and a later one can succeed. Each such try counts. */
        record Again(Duration after, String reason) implements Performed {}

        /** The tool takes no call now, for example at a rate limit. Nothing was written. */
        record NotNow(Duration after) implements Performed {}

        /** The call may have reached the tool. */
        record Unknown() implements Performed {}
    }

    sealed interface Found {
        record Present(String nativeId) implements Found {}

        /** A complete read shows that the action is not in the tool. */
        record Absent() implements Found {}

        /** The read failed or was not complete. */
        record Unknown() implements Found {}
    }
}
