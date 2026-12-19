package de.tum.cit.aet.hephaestus.agentruns.run.personal;

/** Whether a personal attempt still holds its lease; without this bean every personal identity is refused. */
public interface PersonalAttemptLeases {
    boolean isCurrent(PersonalAttemptCredential credential);
}
