import {
	PauseCircle,
	Type,
	CircleAlert,
	ClipboardList,
	Globe,
	LifeBuoy,
	UserRoundX,
} from "lucide-react";
import type { ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import {
	SettingsSections,
	type SettingsSection,
} from "@/components/patterns/page/SettingsSections";
import { rendersContent } from "@/lib/react-node";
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
	/** Whether members get value from the workspace yet. */
	setupSummary?: ReactNode;
	notices?: ReactNode;
	/** The support resources that the workspace saved itself. Absent when it has none. */
	supportResources?: ReactNode;
	workspaceSlug: string;
	name?: ReactNode;
	firstVisit?: ReactNode;
	suspend?: ReactNode;
	publicActivity: WorkspacePublicActivitySettingsProps;
	hiddenPeople: Omit<WorkspaceHiddenPeopleSettingsProps, "workspaceSlug">;
	dangerZone: Omit<WorkspaceDangerZoneSettingsProps, "workspaceSlug">;
}

export function WorkspaceSettingsPage({
	setupSummary,
	notices,
	supportResources,
	workspaceSlug,
	name,
	firstVisit,
	suspend,
	publicActivity,
	hiddenPeople,
	dangerZone,
}: WorkspaceSettingsPageProps) {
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
			id: "setup-summary",
			label: "Setup summary",
			icon: <ClipboardList aria-hidden />,
			content: setupSummary,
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
	return (
		<>
			{notices}
			<SettingsSections sections={sections.filter(({ content }) => rendersContent(content))} />
		</>
	);
}
