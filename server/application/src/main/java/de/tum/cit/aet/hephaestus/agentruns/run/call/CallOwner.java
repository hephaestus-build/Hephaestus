package de.tum.cit.aet.hephaestus.agentruns.run.call;

/** Answers for the attempts of one source. Each port has at most one implementation per source. */
public interface CallOwner {
    CallSource source();
}
