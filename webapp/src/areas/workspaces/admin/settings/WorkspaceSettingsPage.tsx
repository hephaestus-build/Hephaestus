import type { ReactNode } from "react";
import {
	SettingGroup,
	SettingSwitch,
	SettingSkeleton,
} from "@/components/patterns/forms/SettingGroup";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { PanelState } from "@/lib/panel-state";
import { integrationDetail } from "@/lib/provider/integration-details";
import { rendersContent } from "@/lib/react-node";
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

export function WorkspaceSettingsHeader({ headingId }: { headingId?: string }) {
	return <PageHeader title="Workspace settings" headingId={headingId} />;
}

export interface WorkspaceSettingsPageProps {
	showSetup?: ReactNode;
	/** The support resources that the workspace saved itself. Absent when it has none. */
	supportResources?: ReactNode;
	workspaceSlug: string;
	provider?: string;
	practicesEnabled: boolean;
	boardReviews: PanelState<{
		enabled: boolean;
		pending: boolean;
		onChange: (enabled: boolean) => void;
	}>;
	name?: ReactNode;
	firstVisit?: ReactNode;
	suspend?: ReactNode;
	publicActivity: WorkspacePublicActivitySettingsProps;
	hiddenPeople: Omit<WorkspaceHiddenPeopleSettingsProps, "workspaceSlug">;
	dangerZone: Omit<WorkspaceDangerZoneSettingsProps, "workspaceSlug">;
}

export function WorkspaceSettingsPage({
	showSetup,
	supportResources,
	workspaceSlug,
	provider,
	practicesEnabled,
	boardReviews,
	name,
	firstVisit,
	suspend,
	publicActivity,
	hiddenPeople,
	dangerZone,
}: WorkspaceSettingsPageProps) {
	const repositoryActivity = integrationDetail(provider).repositorySettings === true;
	const canUnpublish = publicActivity.state.status === "ready" && publicActivity.state.enabled;
	const hasHiddenPeople =
		hiddenPeople.state.status === "ready" && hiddenPeople.state.people.length > 0;
	const sections = [
		{
			id: "workspace-name",
			content: name,
		},
		{
			id: "first-visit",
			content: firstVisit,
		},
		{
			id: "get-started",
			content: rendersContent(showSetup) && (
				<SettingGroup title="Get started">{showSetup}</SettingGroup>
			),
		},
		{
			id: "board-reviews",
			content: (
				<SettingGroup title="Board reviews">
					{boardReviews.status === "loading" && <SettingSkeleton />}
					{boardReviews.status === "error" && (
						<QueryErrorAlert
							title="We could not load board review settings"
							retrySubject="board reviews"
							{...boardReviews}
						/>
					)}
					{boardReviews.status === "ready" && (
						<SettingSwitch
							label="Enable board reviews"
							description="Members can ask for a review of a FigJam board in the Hephaestus plugin."
							checked={boardReviews.enabled}
							pending={boardReviews.pending}
							data-agent-hidden
							data-agent-confirm="Turns board reviews on or off in this workspace."
							onChange={boardReviews.onChange}
						/>
					)}
				</SettingGroup>
			),
		},
		{
			id: "public-activity",
			content: (repositoryActivity || canUnpublish) && (
				<WorkspacePublicActivitySettings {...publicActivity} />
			),
		},
		{
			id: "capabilities",
			content: (
				<WorkspaceCapabilitiesSettings
					workspaceSlug={workspaceSlug}
					provider={provider}
					practicesEnabled={practicesEnabled}
				/>
			),
		},
		{
			id: "hidden-people",
			content: (repositoryActivity || hasHiddenPeople) && (
				<WorkspaceHiddenPeopleSettings
					workspaceSlug={workspaceSlug}
					provider={provider}
					{...hiddenPeople}
				/>
			),
		},
		{
			id: "support-resources",
			content: supportResources,
		},
		{
			id: "danger-zone",
			content: (
				<WorkspaceDangerZoneSettings
					workspaceSlug={workspaceSlug}
					{...dangerZone}
					suspend={suspend}
				/>
			),
		},
	];
	return (
		<div className="space-y-6">
			{sections
				.filter(({ content }) => rendersContent(content))
				.map(({ id, content }) => (
					<div
						key={id}
						id={id}
						tabIndex={-1}
						className="min-w-0 scroll-mt-20 focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-ring [&_:focus]:scroll-mt-20"
					>
						{content}
					</div>
				))}
		</div>
	);
}
