import { SettingSwitch } from "@/components/patterns/forms/SettingField";
import { SettingGroup, SettingSkeleton } from "@/components/patterns/forms/SettingGroup";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { PanelState } from "@/lib/panel-state";

type OrganizationSwitch = "reviews" | "mentoring";

export interface OrganizationReviewsAndMentoringProps {
	settings: PanelState<{ reviews: boolean; mentoring: boolean }>;
	/** The switch whose change is on its way. Both switches wait for it. */
	saving?: OrganizationSwitch;
	onChange: (which: OrganizationSwitch, enabled: boolean) => void;
}

const SWITCHES = [
	{
		which: "reviews",
		label: "Reviews",
		description:
			"Hephaestus reviews work in the workspaces of this organization. When this is off, no Review starts in any workspace, and a Review that waits or runs ends and keeps its results. Earlier Reviews stay readable.",
		confirm: {
			on: "Lets Reviews start again in the workspaces of this organization.",
			off: "Ends Reviews that wait or run and stops new ones, in every workspace of this organization.",
		},
	},
	{
		which: "mentoring",
		label: "Mentoring",
		description:
			"Hephaestus takes part in shared and private conversations. When this is off, it writes and answers in no workspace, and nothing from that time is sent later. Earlier conversations stay readable.",
		confirm: {
			on: "Lets Hephaestus take part in conversations again in the workspaces of this organization.",
			off: "Stops every shared and private conversation with Hephaestus in this organization.",
		},
	},
] as const;

/**
 * The two switches of an organization. Each one applies to every workspace, and a workspace keeps
 * its own settings while a switch is off.
 */
export function OrganizationReviewsAndMentoring({
	settings,
	saving,
	onChange,
}: OrganizationReviewsAndMentoringProps) {
	return (
		<SettingGroup
			title="Reviews and Mentoring"
			description="Both switches apply to every workspace of this organization. Each workspace keeps its own settings for when a switch is on again."
			aria-busy={settings.status === "loading" || undefined}
			notice={
				settings.status === "error" && (
					<QueryErrorAlert
						title="We could not load the switches of the organization"
						{...settings}
					/>
				)
			}
		>
			{settings.status === "loading" &&
				SWITCHES.map(({ which }) => <SettingSkeleton key={which} />)}
			{settings.status === "ready" &&
				SWITCHES.map(({ which, label, description, confirm }) => (
					<SettingSwitch
						key={which}
						label={label}
						description={description}
						checked={settings[which]}
						pending={saving !== undefined}
						onChange={(enabled) => onChange(which, enabled)}
						data-agent-confirm={settings[which] ? confirm.off : confirm.on}
					/>
				))}
		</SettingGroup>
	);
}
