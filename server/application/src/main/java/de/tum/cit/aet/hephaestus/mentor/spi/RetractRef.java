package de.tum.cit.aet.hephaestus.mentor.spi;

/** A post that the mentor removes, and the effect that removes it. */
public record RetractRef(EffectRef original, EffectRef retract) {}
