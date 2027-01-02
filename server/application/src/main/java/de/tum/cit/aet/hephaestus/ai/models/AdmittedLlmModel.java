package de.tum.cit.aet.hephaestus.ai.models;

/** Authoritative runtime model and price resolved together at admission. */
public record AdmittedLlmModel(
        ResolvedLlmModel resolved, LlmModelResolver.ConnectionRef connection, LlmPriceSnapshot price) {}
