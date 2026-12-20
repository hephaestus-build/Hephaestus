/**
 * What a run needs from AI Models, said in the run's own facts. AI Models implements these ports and keeps purpose
 * and protocol resolution, prices, budgets and credentials to itself. The runtime adapters of Reviews and the AI Mentor
 * call them, so neither depends on AI Models and AI Models depends on neither.
 */
@NamedInterface("run-model")
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns.run.model;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;

