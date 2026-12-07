package de.tum.cit.aet.hephaestus.mentor.spi;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Operator settings shared by the mentor runtime and the conversation routes.
 *
 * @param appQuestionsEnabled lets people ask questions in their own conversation and delete their whole workspace
 *     conversation. Keep it off until a release that answers app questions: while it is on, questions are stored but
 *     not answered
 */
@ConfigurationProperties(prefix = "hephaestus.mentor.runtime")
public record MentorRuntimeProperties(@DefaultValue("false") boolean appQuestionsEnabled) {}
