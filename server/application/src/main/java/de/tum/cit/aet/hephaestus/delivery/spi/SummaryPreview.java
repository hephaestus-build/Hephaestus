package de.tum.cit.aet.hephaestus.delivery.spi;

/** The same escaped words as a summary on the work, without posting or adding delivery markers. */
@FunctionalInterface
public interface SummaryPreview {
    String render(SummaryComment comment);
}
