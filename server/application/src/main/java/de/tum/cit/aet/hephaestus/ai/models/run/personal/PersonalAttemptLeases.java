package de.tum.cit.aet.hephaestus.ai.models.run.personal;

/** Whether a personal attempt still holds its lease; without this bean every personal identity is refused. */
public interface PersonalAttemptLeases {
    boolean isCurrent(PersonalAttemptCredential credential);
}
