import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { PanelState } from "@/lib/panel-state";

type OrganizationSwitch = "reviews" | "mentoring";

interface OrganizationReviewsAndMentoringProps {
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
			"Hephaestus reviews work in the workspaces of this organization. When this is off, no new Reviews start in any workspace. A running Review finishes, and earlier Reviews stay readable.",
		confirm: {
			on: "Lets Reviews start again in the workspaces of this organization.",
			off: "Stops new Reviews in every workspace of this organization.",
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
		<Section
			level={2}
			title="Reviews and Mentoring"
			description="Both switches apply to every workspace of this organization. Each workspace keeps its own settings for when a switch is on again."
		>
			{settings.status === "loading" && (
				<LoadingRegion label="Loading the switches of the organization…">
					<Skeleton className="h-32 w-full" />
				</LoadingRegion>
			)}
			{settings.status === "error" && (
				<QueryErrorAlert title="We could not load the switches of the organization" {...settings} />
			)}
			{settings.status === "ready" && (
				<div className="space-y-4">
					{SWITCHES.map(({ which, label, description, confirm }) => (
						<Field key={which} orientation="horizontal">
							<FieldContent>
								<FieldLabel>{label}</FieldLabel>
								<FieldDescription>{description}</FieldDescription>
							</FieldContent>
							<Switch
								data-agent-confirm={settings[which] ? confirm.off : confirm.on}
								checked={settings[which]}
								pending={saving !== undefined}
								onCheckedChange={(enabled, details) => {
									details.cancel();
									onChange(which, enabled);
								}}
							/>
						</Field>
					))}
				</div>
			)}
		</Section>
	);
}
