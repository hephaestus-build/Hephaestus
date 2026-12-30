package de.tum.cit.aet.hephaestus.mentor.integrations.slack.preferences;

import java.util.List;
import org.jspecify.annotations.NonNull;

public record SlackUserPreferencesDTO(@NonNull List<WorkspaceSlackPreferencesDTO> workspaces) {}
