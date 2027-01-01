package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.access.spi.ItemSourceAccess;

/** A submission belongs to its workspace. There is no remote connection or provider to select. */
public interface SubmissionPins extends WorkPins, ItemSourceAccess {}
