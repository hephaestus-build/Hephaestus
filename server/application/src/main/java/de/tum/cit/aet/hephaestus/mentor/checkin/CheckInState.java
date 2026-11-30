package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;

/** {@code STOPPED} is final: to start again, the person agrees a new check-in. */
@Schema(name = "CheckInState")
public enum CheckInState {
    ACTIVE,
    PAUSED,
    STOPPED
}
