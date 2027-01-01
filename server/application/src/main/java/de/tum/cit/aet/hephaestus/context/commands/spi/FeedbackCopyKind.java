package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;

public enum FeedbackCopyKind {
    SUMMARY,
    LINE_NOTE,
    FILE_NOTE,
    CHAT_TURN;

    public LabelDTO label() {
        return MentoringCopy.label(MentoringCopy.code("feedback.copy-kind.", this));
    }
}
