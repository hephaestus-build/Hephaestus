package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;

public final class ReviewThreadContentSource {
    private ReviewThreadContentSource() {}

    public static final SourceKind KIND = new SourceKind("scm.review-threads");
}
