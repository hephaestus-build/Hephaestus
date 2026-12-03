package de.tum.cit.aet.hephaestus.agent.config;

import org.jspecify.annotations.NonNull;

/** The signed-in person's readiness for personal AI conversations, and nothing about the instance's budget. */
public record PersonalAiReadinessDTO(@NonNull PersonalAiReadiness readiness) {}
