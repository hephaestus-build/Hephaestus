/**
 * The logger, spans and event counters of Mentoring. They accept declared events and fields only, so no content of a
 * conversation reaches them. The package is in the lowest part of Mentoring because every part writes through it.
 */
@NullMarked
package de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry;

import org.jspecify.annotations.NullMarked;
