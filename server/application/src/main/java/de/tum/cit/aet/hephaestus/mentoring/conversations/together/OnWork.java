package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions.Offered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the shared session of an item can read and send there. The session decides, and only {@link #say} and
 * {@link #answer} send to the work of an item: no review and no plan does.
 */
public interface OnWork {
    /**
     * @param findings the words of each problem that may be written on the work now
     * @param blocked why the other open entries may not be said there now. It names no private cause
     */
    record View(Map<UUID, Finding> findings, Map<EntryKey, String> blocked) {}

    /** @param quotes the exact words of the work that the finding rests on */
    record Finding(
            String practice,
            boolean commentAtPlace,
            String severity,
            String statement,
            @Nullable String why,
            @Nullable String nextStep,
            List<Quote> quotes) {}

    record Quote(@Nullable String path, @Nullable Integer line, String text) {}

    /** An action that the integration, the account and the setting of the workspace allow on the item now. */
    record Offer(
            String name,
            String words,
            List<Input> inputs,
            List<Own> own,
            Optional<Operation> operation,
            Set<ActionInput.Reach> reach) {
        public Offer(String name, String words, List<Input> inputs, List<Own> own) {
            this(name, words, inputs, own, Optional.empty(), Set.of());
        }
    }

    record Input(String name, String words, boolean required) {}

    /** An earlier text of Hephaestus that the action can change. */
    record Own(String key, String name, Instant at, Optional<String> thread, Optional<String> text) {}

    Optional<ScopedValue.Carrier> prepare(long workspaceId, long itemId);

    Optional<Current> current(long workspaceId, long itemId, Optional<String> thread, String text, String call);

    /** Bound only while the data read outside the transaction is admitted by the plan. */
    ScopedValue<Current> CURRENT = ScopedValue.newInstance();

    record Current(
            Principal owner,
            long item,
            Optional<String> thread,
            State seen,
            List<Offered> offers,
            Set<String> readableLinks,
            String call) {}

    /**
     * What the conversation of this thread has not heard of its place. Empty when the tool cannot say now. It asks the
     * tool, so it runs in no transaction.
     */
    Optional<PlaceNews> news(long workspaceId, long itemId, String thread, String question, Optional<String> since);

    Optional<Intent> receipt(long workspaceId, long itemId, String key);

    View view(long workspaceId, long itemId, Picture plan);

    /** It can ask the tool, so it runs in no transaction. */
    List<Offer> offers(long workspaceId, long itemId);

    /**
     * What the session has to decide about comments that asked for a review and started none.
     *
     * @param read the number up to which the session has read all news after it decided; null when anything else waits
     *     for it, or the item has no news
     */
    record Asked(List<Request> requests, @Nullable Long read) {}

    /**
     * @param offered whether the integration, the account and the setting of the workspace allow an answer now, and the
     *     request is not too old for one
     */
    record Request(String id, boolean offered) {}

    /** The requests without a decision. It can ask the tool, so it runs in no transaction. */
    Asked asked(long workspaceId, long itemId);

    /**
     * Carries out what the session decided about one request: the comment gets the fixed text with the reason, or the
     * plan keeps that it gets no answer. A second decision about the same request changes nothing. It can
     * ask the tool, so it runs in no transaction.
     */
    void answer(long workspaceId, long itemId, String request, boolean say);

    /**
     * Sends what the session decided, or refuses with the reason. The same key a second time answers what became of the
     * first send and sends nothing.
     *
     * @param action the action that the integration of the item declares, with its inputs by name
     * @param model the model of the session, as its provider names it, for the signed record of the text; null when it
     *     is not known
     */
    Answer<Intent> say(
            long workspaceId,
            long itemId,
            ItemSends.Send send,
            String action,
            Map<String, String> inputs,
            @Nullable String model);
}
