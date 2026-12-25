package de.tum.cit.aet.hephaestus.work.spi;

public enum ItemCaptureCode {
    ITEM_REMOVED,
    ITEM_NOT_VISIBLE,
    VERSION_UNAVAILABLE,
    SOURCE_NOT_READY,
    CONSENT_WITHHELD,
    /**
     * A read of the source failed for a cause that another attempt can pass: the provider, the network, the local Git
     * mirror or a file on this server. A cause that stays has its own code.
     */
    CAPTURE_FAILED,
    /**
     * The work is a kind of file that Hephaestus cannot read, such as a binary file. The same file reads the same on every
     * attempt, so no attempt runs again. It describes the file's kind, never the work.
     */
    UNREADABLE_FILE_KIND,
    /**
     * A record that Hephaestus stored itself is invalid, such as a retained occasion that does not parse or a review job
     * without its commit. Only a repair of the record helps, so no attempt runs again, and an operator is told. The
     * message names the record by its id and never holds content, so the server can log it.
     */
    STORED_RECORD_INVALID,
    /**
     * The source is larger than its capture limit, such as a repository snapshot over
     * {@code hephaestus.git.max-snapshot-bytes}. The same work has the same size on every attempt, so no attempt runs
     * again. It describes the size of the source, not the work.
     */
    SOURCE_TOO_LARGE,
    /**
     * A server could not build a checkout that another server captured with the recorded commit, tree and checkout
     * digest. The work is unchanged; the copy is not available here.
     */
    CHECKOUT_UNVERIFIED,
    /**
     * An event review's occasion has no usable record of the work as it was: none was kept, or it expired, was erased
     * or exceeded the size limit. It never becomes available later, and the source never substitutes the current work.
     */
    OCCASION_EVIDENCE_UNAVAILABLE;

    /**
     * The code as an answer to staff and a log line name it. What a person set for themselves is private (ADR 0125
     * decision 1), so a consent that is not in place reads as work that Hephaestus may not read, as a lost connection or
     * permission does.
     */
    public ItemCaptureCode shownToStaff() {
        return this == CONSENT_WITHHELD ? ITEM_NOT_VISIBLE : this;
    }
}
