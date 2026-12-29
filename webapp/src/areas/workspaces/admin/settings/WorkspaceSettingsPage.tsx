import {
	Blocks,
	CircleAlert,
	ClipboardList,
	Globe,
	KeyRound,
	LifeBuoy,
	Plug,
	StickyNote,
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
import { PAGE_LABELS } from "@/lib/navigation-labels";
import type { PanelState } from "@/lib/panel-state";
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
	return (
		<PageHeader
			title={PAGE_LABELS["workspace-settings"]}
			headingId={headingId}
			description="Manage workspace features, access, and public activity."
		/>
	);
}

export interface WorkspaceSettingsPageProps {
	showSetup?: ReactNode;
	connectionNotices?: ReactNode;
	/** The support resources that the workspace saved itself. Absent when it has none. */
	supportResources?: ReactNode;
	security?: ReactNode;
	/** The connected MCP clients; absent while the instance has MCP clients turned off. */
	mcpClients?: ReactNode;
	workspaceSlug: string;
	practicesEnabled: boolean;
	boardReviews: PanelState<{
		enabled: boolean;
		pending: boolean;
		onChange: (enabled: boolean) => void;
	}>;
	publicActivity: WorkspacePublicActivitySettingsProps;
	hiddenPeople: Omit<WorkspaceHiddenPeopleSettingsProps, "workspaceSlug">;
	dangerZone: Omit<WorkspaceDangerZoneSettingsProps, "workspaceSlug">;
}

export function WorkspaceSettingsPage({
	showSetup,
	connectionNotices,
	supportResources,
	security,
	mcpClients,
	workspaceSlug,
	practicesEnabled,
	boardReviews,
	publicActivity,
	hiddenPeople,
	dangerZone,
}: WorkspaceSettingsPageProps) {
	const sections: SettingsSection[] = [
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
			id: "capabilities",
			label: "Capabilities",
			icon: <Blocks aria-hidden />,
			content: (
				<WorkspaceCapabilitiesSettings
					workspaceSlug={workspaceSlug}
					practicesEnabled={practicesEnabled}
				/>
			),
		},
		{
			id: "connection-notices",
			label: "Connection notices",
			icon: <Plug aria-hidden />,
			content: connectionNotices,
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
			content: <WorkspacePublicActivitySettings {...publicActivity} />,
		},
		{
			id: "hidden-people",
			label: "Hidden people",
			icon: <UserRoundX aria-hidden />,
			content: <WorkspaceHiddenPeopleSettings workspaceSlug={workspaceSlug} {...hiddenPeople} />,
		},
		{
			id: "support-resources",
			label: "Support resources",
			icon: <LifeBuoy aria-hidden />,
			content: supportResources,
		},
		{
			id: "admin-passkeys",
			label: "Admin passkeys",
			icon: <KeyRound aria-hidden />,
			content: security,
		},
		{
			id: "mcp-clients",
			label: "Connected MCP clients",
			icon: <Plug aria-hidden />,
			content: mcpClients,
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
