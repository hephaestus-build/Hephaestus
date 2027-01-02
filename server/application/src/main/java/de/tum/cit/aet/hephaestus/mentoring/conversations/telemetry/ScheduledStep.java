package de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry;

/** One step of a scheduled pass. */
public final class ScheduledStep {

    private ScheduledStep() {}

    /** Runs the step. If it fails, this records the failure, and the pass goes on. */
    public static void run(MentoringLog log, long workspaceId, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException failure) {
            log.error(
                    MentoringLogEvent.OPERATION_FAILED,
                    failure,
                    MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, workspaceId));
        }
    }
}
