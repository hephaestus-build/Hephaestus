package de.tum.cit.aet.hephaestus.evidence.capture;

import de.tum.cit.aet.hephaestus.evidence.SourceCaptureState;

/**
 * What a capture stages in place of words that it leaves out because their author refuses AI processing of them. The
 * marker shows that a message exists and names nobody. The source that holds it is partial and states
 * {@link #LIMITATION}; see {@link SourceCaptureState.Available#readsAsComplete} for what that still allows.
 */
public final class LeftOutWords {
    public static final String MARKER = "A message that Hephaestus may not read.";
    public static final String LIMITATION = SourceCaptureState.Available.WORDS_LEFT_OUT;

    private LeftOutWords() {}
}
