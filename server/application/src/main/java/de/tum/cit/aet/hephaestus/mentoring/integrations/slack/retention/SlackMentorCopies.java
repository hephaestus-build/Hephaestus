package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention;

/** Ends what the sessions of a workspace hold from its Slack. The transaction of the caller stores the work. */
public interface SlackMentorCopies {
    /** What people wrote to Hephaestus over the connection to this team. */
    void forgetTeam(long workspaceId, String team);

    /** What sessions wrote after they looked at messages of the workspace. */
    void forgetLooks(long workspaceId);
}
