package de.tum.cit.aet.hephaestus.profile.goals;

import java.util.UUID;

/** The competency that a goal names, with the workspace that it belongs to. */
public interface GoalCompetency {
    UUID getGoalId();

    long getWorkspaceId();

    String getWorkspaceSlug();

    String getKey();

    String getName();
}
