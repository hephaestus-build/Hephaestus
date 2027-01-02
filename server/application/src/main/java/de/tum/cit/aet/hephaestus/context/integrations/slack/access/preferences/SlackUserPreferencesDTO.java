package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import java.util.List;
import org.jspecify.annotations.NonNull;

public record SlackUserPreferencesDTO(@NonNull List<WorkspaceSlackPreferencesDTO> workspaces) {}
