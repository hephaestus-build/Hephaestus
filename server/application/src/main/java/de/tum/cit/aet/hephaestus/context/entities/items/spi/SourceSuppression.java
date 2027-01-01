package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/** Whether a source may be processed, and the cause when it may not. Each cause is its own stop reason. */
public enum SourceSuppression {
    /** No person that the source's attribution names is restricted. */
    NONE,
    /** A person that the source's attribution names is restricted. */
    PERSON_RESTRICTED,
    /** No holder attributes the source's kind, so nobody can prove that it names no restricted person. */
    ATTRIBUTION_UNKNOWN;

    public boolean suppressed() {
        return this != NONE;
    }
}
