package de.tum.cit.aet.hephaestus.reviews.model;

import org.springframework.modulith.NamedInterface;

/** What a quote does in its result. */
@NamedInterface(name = "model", propagate = false)
public enum EvidenceUse {
    /** It proves a claim of the result, or the problem that the row names. */
    CLAIM,
    /** It shows the practice done well or done badly. */
    EXAMPLE,
    /** It is the place that an open question is about. */
    QUESTION
}
