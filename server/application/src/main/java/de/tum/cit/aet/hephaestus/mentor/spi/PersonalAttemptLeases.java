package de.tum.cit.aet.hephaestus.mentor.spi;

/** Whether a personal attempt still holds its lease; without this bean every personal identity is refused. */
public interface PersonalAttemptLeases {
    boolean isCurrent(PersonalAttemptCredential credential);
}
