import { ResearchDetails, ResearchSummary } from "@/areas/accounts/auth/consent-wording";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";
import type { LoadState } from "@/lib/panel-state";

export interface ResearchParticipationSectionProps {
	/** The organization running the research, named beside the control so the reader knows whom the answer is for. */
	organization: string;
	participateInResearch: boolean;
	onToggleResearch: (checked: boolean) => void;
	state: LoadState;
	pending?: boolean;
}

export function ResearchParticipationSection({
	organization,
	participateInResearch,
	onToggleResearch,
	state,
	pending = false,
}: ResearchParticipationSectionProps) {
	return (
		<Section
			title="Research participation"
			size="lg"
			description="This is optional. Hephaestus works the same whichever you choose."
		>
			{state.status === "error" ? (
				<QueryErrorAlert title="We could not load your research choice" {...state} />
			) : (
				<>
					<ResearchSummary organization={organization} id="research-summary" />
					<ResearchDetails organization={organization} />
					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel>Allow research use of my data</FieldLabel>
							<FieldDescription>
								Turn this off to withdraw. Hephaestus records your answer with the date and the
								version of the text you saw.
							</FieldDescription>
						</FieldContent>
						<Switch
							id="research-participation"
							checked={participateInResearch}
							// The switch shows the saved value, so it refuses the change and asks for it instead.
							onCheckedChange={(checked, details) => {
								details.cancel();
								onToggleResearch(checked);
							}}
							disabled={state.status === "loading"}
							pending={pending}
							aria-busy={state.status === "loading" || pending}
							aria-describedby="research-summary"
							data-agent-hidden
							data-agent-confirm="Gives or withdraws your consent to research use of your data."
						/>
					</Field>
				</>
			)}
		</Section>
	);
}
