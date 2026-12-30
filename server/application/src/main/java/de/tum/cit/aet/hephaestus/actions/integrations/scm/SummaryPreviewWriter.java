package de.tum.cit.aet.hephaestus.actions.integrations.scm;

import de.tum.cit.aet.hephaestus.actions.scm.feedback.CommentText;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryPreview;
import org.springframework.stereotype.Component;

@Component
class SummaryPreviewWriter implements SummaryPreview {
    @Override
    public String render(SummaryComment comment) {
        return CommentText.summary(comment);
    }
}
