package de.tum.cit.aet.hephaestus.learning;

import com.fasterxml.jackson.annotation.JsonInclude;

/** An entry of Learning in the words of its current version, or of its draft if it was never published. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningRefDTO(String key, LearningKind kind, LearningType type, String name, LearningState state) {}
