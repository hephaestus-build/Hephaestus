package de.tum.cit.aet.hephaestus.learning.contract;

/** An entry of Learning in the words of its current version, or of its draft if it was never published. */
public record LearningRefDTO(String key, LearningKind kind, String name, LearningState state) {}
