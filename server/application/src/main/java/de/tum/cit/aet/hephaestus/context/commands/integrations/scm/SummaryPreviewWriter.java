package de.tum.cit.aet.hephaestus.context.commands.integrations.scm;

import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.CommentText;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryPreview;
import org.springframework.stereotype.Component;

@Component
class SummaryPreviewWriter implements SummaryPreview {
    @Override
    public String render(SummaryComment comment) {
        return CommentText.summary(comment);
    }
}
