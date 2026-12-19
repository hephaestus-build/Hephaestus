/**
 * The guardrails of a copy on the work (ADR 0121 decision 7): the destination rules, the observation references, the
 * required problems and the Markdown sanitization. They are pure functions over the server's facts. They return a
 * typed refusal and write no copy state. The composer calls them on each tool call and again at commit.
 */
@NamedInterface("guardrail")
@NullMarked
package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
