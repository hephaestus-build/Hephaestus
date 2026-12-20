package de.tum.cit.aet.hephaestus.mentor.agent.conversation;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Instance-level conversation knobs. LLM provider / credentials / model / timeout all come from the
 * workspace's {@code CONVERSATION} model assignment, which AI Models resolves; the only knob worth setting
 * per deployment is the prompt-size guard.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.conversation.agent")
public record ConversationAgentProperties(
        @DefaultValue("100000") @Min(1) int maxPromptChars) {}
