package de.tum.cit.aet.hephaestus.reviews.evidence.model;

import org.springframework.modulith.NamedInterface;

/** What a quote does in its check. */
@NamedInterface(name = "model", propagate = false)
public enum EvidenceUse {
    /** It proves a claim of the check, or the problem that the row names. */
    CLAIM,
    /** It shows the practice done well or done badly. */
    EXAMPLE,
    /** It is the place that an open question is about. */
    QUESTION
}
