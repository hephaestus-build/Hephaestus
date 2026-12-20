package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import java.util.List;
import org.jspecify.annotations.NonNull;

public record SlackUserPreferencesDTO(@NonNull List<SlackUserWorkspacePreferencesDTO> workspaces) {}
