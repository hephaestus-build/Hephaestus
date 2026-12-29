package de.tum.cit.aet.hephaestus.reviews.review;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "review", propagate = false)
public enum ReviewScopeMode {
    ALL,
    SELECTED
}
