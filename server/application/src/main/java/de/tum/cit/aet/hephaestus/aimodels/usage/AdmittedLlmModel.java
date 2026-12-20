package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ResolvedLlmModel;

/** Authoritative runtime model and price resolved together at admission. */
public record AdmittedLlmModel(
        ResolvedLlmModel resolved, LlmModelResolver.ConnectionRef connection, LlmPriceSnapshot price) {}
