package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.Collection;
import java.util.Map;

/** How the removal of a person's posts ended, read by the erasure's next pass. Ids and codes only, never text. */
public interface EffectOutcomes {
    /** Keyed by the original effect. An original that was never posted is {@code ABSENT}. */
    Map<EffectRef, RetractOutcome> of(Collection<EffectRef> originals);

    /**
     * The original's Slack locator, in the form of {@code ConversationSlackReplyLocators}: {@code
     * slack:<team>/<channel>/<ts>}, or {@code slack:<team>/<channel>?after=<question ts>} with {@code &thread=<root>}
     * when the post's time is not known.
     */
    Map<EffectRef, String> slackLocators(Collection<EffectRef> originals);
}
