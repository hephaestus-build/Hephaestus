package de.tum.cit.aet.hephaestus.context.commands.action;

/**
 * What happens to an action while its workspace is not active. An action that is {@link #WITHHELD} also ends when
 * the restore hold was on after it was queued ({@link ActionStopReason#SILENCED}).
 */
public enum InactiveWorkspace {
    /**
     * It ends with {@link ActionStopReason#WORKSPACE_INACTIVE}, and a later resume does not send it. If its write may have
     * started, it runs, because only a readback can settle it.
     */
    WITHHELD,
    /** It waits for the resume and spends no attempt. If its write may have started, it reads back after the resume. */
    WAITS,
    /** It runs, because the adapter has a reason to reach the provider, or because the action is not the workspace's. */
    ADAPTER_DECIDES
}
