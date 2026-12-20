/**
 * What the model proxy asks the module that owns an attempt, for each model call of that attempt. Reviews and the AI
 * Mentor implement these ports, one per {@link CallSource}. AI Models calls them and keeps routing, prices, budgets,
 * credentials and the ledger to itself, so it depends on neither.
 */
@NamedInterface("run-call")
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns.run.call;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;

