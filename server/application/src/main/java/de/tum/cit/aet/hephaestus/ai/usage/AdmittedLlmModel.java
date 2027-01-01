package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.ResolvedLlmModel;

/** Authoritative runtime model and price resolved together at admission. */
public record AdmittedLlmModel(
        ResolvedLlmModel resolved, LlmModelResolver.ConnectionRef connection, LlmPriceSnapshot price) {}
