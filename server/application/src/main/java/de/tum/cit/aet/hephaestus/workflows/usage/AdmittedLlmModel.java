package de.tum.cit.aet.hephaestus.workflows.usage;

import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.workflows.catalog.ResolvedLlmModel;

/** Authoritative runtime model and price resolved together at admission. */
public record AdmittedLlmModel(
        ResolvedLlmModel resolved, LlmModelResolver.ConnectionRef connection, LlmPriceSnapshot price) {}
