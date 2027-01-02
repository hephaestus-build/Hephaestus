package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events;

import de.tum.cit.aet.hephaestus.accounts.account.operator.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Narrow keyword guard for conversation DMs. It is not a general moderation or crisis-detection system. */
public class KeywordSlackConversationInputGuard implements SlackConversationInputGuard {

    private static final Logger log = LoggerFactory.getLogger(KeywordSlackConversationInputGuard.class);

    private static final List<String> SELF_HARM_CUES = List.of(
            "kill myself",
            "killing myself",
            "suicide",
            "suicidal",
            "end my life",
            "want to die",
            "kill me",
            "hurt myself",
            "harming myself",
            "self harm",
            "self-harm",
            "no reason to live");

    private static final List<String> HARASSMENT_CUES = List.of(
            "kill you", "kys", "i hate you", "you're worthless", "you are worthless", "shut up you", "stupid bot");

    public static final String SELF_HARM_RESPONSE =
            "It sounds like you may be going through something really hard. Hephaestus is not the right kind of help for "
                    + "this, and it is not a crisis service. Please reach out to someone who can support you right now. In "
                    + "many countries you can call or text a crisis line (for example 988 in the US/Canada), or contact your "
                    + "local emergency services. You deserve real support, and it’s okay to ask for it.";

    public static final String THREADING_RESPONSE =
            "I reply where you ask. In a connected channel, start your question with @Hephaestus and I’ll answer in the thread.";

    private final OperatorStatementQuery operator;

    public KeywordSlackConversationInputGuard(OperatorStatementQuery operator) {
        this.operator = operator;
    }

    @Override
    public Verdict decide(String text) {
        if (text == null || text.isBlank()) {
            return new Verdict(Action.ALLOW, null);
        }
        Optional<String> support = supportReply(text);
        if (support.isPresent()) {
            return new Verdict(Action.REPLY, support.get());
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        if (containsAny(normalized, HARASSMENT_CUES)) {
            return new Verdict(Action.IGNORE, null);
        }
        if (isSlackThreadingQuestion(normalized)) {
            return new Verdict(Action.REPLY, THREADING_RESPONSE);
        }
        return new Verdict(Action.ALLOW, null);
    }

    @Override
    public Optional<String> supportReply(String text) {
        if (!containsAny(text.toLowerCase(Locale.ROOT), SELF_HARM_CUES)) return Optional.empty();
        String resources = instanceSupportText();
        if (resources == null) return Optional.of(SELF_HARM_RESPONSE);
        return Optional.of(
                SELF_HARM_RESPONSE + "\n\nYou can also find help here:\n" + SlackConversationPosts.escape(resources));
    }

    /** The person needs the fixed reply now, so a failed read of the added text must not hold it back for a retry. */
    private @Nullable String instanceSupportText() {
        try {
            return operator.operatorStatement().supportResources();
        } catch (RuntimeException failure) {
            log.warn("Could not read the instance support text", failure);
            return null;
        }
    }

    private static boolean isSlackThreadingQuestion(String normalized) {
        return (normalized.contains("chat thread")
                || normalized.contains("dm thread")
                || normalized.contains("main chat")
                || normalized.contains("channel repl")
                || normalized.contains("reply in thread")
                || normalized.contains("reply in a thread"));
    }

    private static boolean containsAny(String haystack, List<String> needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
