package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.mentor.composer.JsonText;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/** The blocks of the practice page's prompt, each within the size that a composition of both destinations gives it. */
final class PracticePageBlocks {
    private static final StringNode TOO_LARGE =
            StringNode.valueOf("Too large to show here; not available in this turn.");

    private PracticePageBlocks() {}

    /**
     * The person's earlier feedback on the page, within the size that a composition of both destinations gives it:
     * without its words when they are too many, and left out when its facts alone are too many. A note for a conversation
     * counts in that size, so no card is given that the composition would leave out, and is then left out itself.
     */
    static JsonNode history(JsonNode history) {
        if (!(history instanceof ObjectNode said)) return history;
        if (!deliveredFits(said)) {
            said.path("delivered").forEach(entry -> ((ObjectNode) entry).remove("body"));
            if (!deliveredFits(said)) return TOO_LARGE;
        }
        for (String pieces : List.of("delivered", "queued")) {
            var onPage = said.path(pieces)
                    .valueStream()
                    .filter(entry -> FeedbackDestination.PRACTICE_PAGE
                            .name()
                            .equals(entry.path("destination").asString("")))
                    .toList();
            said.putArray(pieces).addAll(onPage);
        }
        return said;
    }

    /** Measures the same block as the composition's own prompt: the delivered feedback, without what still waits. */
    private static boolean deliveredFits(ObjectNode said) {
        var block = said.objectNode();
        block.set("readAt", said.path("readAt"));
        block.set("coverage", said.path("coverage"));
        block.put("recordRole", "RECORDED_DELIVERY");
        block.set("feedback", said.path("delivered"));
        return JsonText.stringify(block, 1).length() <= JsonText.BLOCK_LIMIT;
    }

    /** The block, or a short sentence in its place when it is too large. */
    static JsonNode shown(JsonNode block, int indent) {
        return JsonText.stringify(block, indent).length() <= JsonText.BLOCK_LIMIT ? block : TOO_LARGE;
    }
}
