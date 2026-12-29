package de.tum.cit.aet.hephaestus.delivery.provider.scm;

import de.tum.cit.aet.hephaestus.delivery.scm.feedback.CommentText;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryPreview;
import org.springframework.stereotype.Component;

@Component
class SummaryPreviewWriter implements SummaryPreview {
    @Override
    public String render(SummaryComment comment) {
        return CommentText.summary(comment);
    }
}
