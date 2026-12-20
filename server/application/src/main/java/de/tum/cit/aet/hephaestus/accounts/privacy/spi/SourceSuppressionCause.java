package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** The processing fence for a stage that records why it stopped: it also names the cause of a source's suppression. */
public interface SourceSuppressionCause extends PersonProcessingSuppression {
    /** {@link #isSourceSuppressed} with its cause. */
    SourceSuppression sourceSuppression(long workspaceId, String itemKind, long sourceId);
}
