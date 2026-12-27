import type { ReactNode } from "react";
import { WorkspaceCapabilitiesSettings } from "./WorkspaceCapabilitiesSettings";
import {
	WorkspaceDangerZoneSettings,
	type WorkspaceDangerZoneSettingsProps,
} from "./WorkspaceDangerZoneSettings";
import {
	WorkspaceHiddenPeopleSettings,
	type WorkspaceHiddenPeopleSettingsProps,
} from "./WorkspaceHiddenPeopleSettings";
import {
	WorkspacePublicActivitySettings,
	type WorkspacePublicActivitySettingsProps,
} from "./WorkspacePublicActivitySettings";

export interface WorkspaceSettingsPageProps {
	/** Whether members get value from the workspace yet, first because it is what an admin acts on. */
	setupSummary?: ReactNode;
	notices?: ReactNode;
	/** The support resources that the workspace saved itself. Absent when it has none. */
	supportResources?: ReactNode;
	security?: ReactNode;
	/** The connected MCP clients; absent while the instance has MCP clients turned off. */
	mcpClients?: ReactNode;
	workspaceSlug: string;
	practicesEnabled: boolean;
	publicActivity: WorkspacePublicActivitySettingsProps;
	hiddenPeople: Omit<WorkspaceHiddenPeopleSettingsProps, "workspaceSlug">;
	dangerZone: Omit<WorkspaceDangerZoneSettingsProps, "workspaceSlug">;
}

export function WorkspaceSettingsPage({
	setupSummary,
	notices,
	supportResources,
	security,
	mcpClients,
	workspaceSlug,
	practicesEnabled,
	publicActivity,
	hiddenPeople,
	dangerZone,
}: WorkspaceSettingsPageProps) {
	return (
		<div className="max-w-4xl space-y-10">
			{notices}
			{setupSummary}
			<WorkspaceCapabilitiesSettings
				workspaceSlug={workspaceSlug}
				practicesEnabled={practicesEnabled}
			/>
			<WorkspacePublicActivitySettings {...publicActivity} />
			<WorkspaceHiddenPeopleSettings workspaceSlug={workspaceSlug} {...hiddenPeople} />
			{supportResources}
			{security}
			{mcpClients}
			<WorkspaceDangerZoneSettings workspaceSlug={workspaceSlug} {...dangerZone} />
		</div>
	);
}
