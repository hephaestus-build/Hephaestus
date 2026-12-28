import {
	PauseCircle,
	StickyNote,
	Type,
	CircleAlert,
	ClipboardList,
	Blocks,
	Globe,
	LifeBuoy,
	UserRoundX,
} from "lucide-react";
import type { ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { Section } from "@/components/patterns/page/Section";
import {
	SettingsSections,
	type SettingsSection,
} from "@/components/patterns/page/SettingsSections";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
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
	const sections: SettingsSection[] = [
		{
			id: "workspace-name",
			label: "Name",
			icon: <Type aria-hidden />,
			content: name,
		},
		{
			id: "first-visit",
			label: "First visit",
			icon: <ClipboardList aria-hidden />,
			content: firstVisit,
		},
		{
			id: "get-started",
			label: "Get started",
			icon: <ClipboardList aria-hidden />,
			content: rendersContent(showSetup) && (
				<Section title="Get started" size="lg">
					{showSetup}
				</Section>
			),
		},
		{
			id: "board-reviews",
			label: "Board reviews",
			icon: <StickyNote aria-hidden />,
			content: (
				<Section size="lg" title="Board reviews">
					{boardReviews.status === "loading" && <Skeleton className="h-16 rounded-lg" />}
					{boardReviews.status === "error" && (
						<QueryErrorAlert
							title="We could not load board review settings"
							retrySubject="board reviews"
							{...boardReviews}
						/>
					)}
					{boardReviews.status === "ready" && (
						<Field orientation="horizontal" className="rounded-lg border p-4">
							<FieldContent>
								<FieldLabel>Enable board reviews</FieldLabel>
								<FieldDescription>
									Members can ask for a review of a FigJam board in the Hephaestus plugin.
								</FieldDescription>
							</FieldContent>
							<Switch
								checked={boardReviews.enabled}
								pending={boardReviews.pending}
								data-agent-hidden
								data-agent-confirm="Turns board reviews on or off in this workspace."
								onCheckedChange={(enabled, details) => {
									details.cancel();
									boardReviews.onChange(enabled);
								}}
							/>
						</Field>
					)}
				</Section>
			),
		},
		{
			id: "public-activity",
			label: "Public activity page",
			icon: <Globe aria-hidden />,
			content: (repositoryActivity || canUnpublish) && (
				<WorkspacePublicActivitySettings {...publicActivity} />
			),
		},
		{
			id: "capabilities",
			label: "Capabilities",
			icon: <Blocks aria-hidden />,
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
			label: "Hidden people",
			icon: <UserRoundX aria-hidden />,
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
			label: "Support resources",
			icon: <LifeBuoy aria-hidden />,
			content: supportResources,
		},
		{
			id: "suspend",
			label: "Suspend workspace",
			icon: <PauseCircle aria-hidden />,
			content: suspend,
		},
		{
			id: "danger-zone",
			label: "Danger zone",
			icon: <CircleAlert aria-hidden />,
			content: <WorkspaceDangerZoneSettings workspaceSlug={workspaceSlug} {...dangerZone} />,
		},
	];
	return <SettingsSections sections={sections.filter(({ content }) => rendersContent(content))} />;
}
