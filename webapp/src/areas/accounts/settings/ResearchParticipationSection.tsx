import { ResearchDetails, ResearchSummary } from "@/areas/accounts/auth/consent-wording";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";

export interface ResearchParticipationSectionProps {
	/** The organization running the research, named beside the control so the reader knows whom the answer is for. */
	organization: string;
	participateInResearch: boolean;
	onToggleResearch: (checked: boolean) => void;
	loading?: boolean;
	pending?: boolean;
	isError?: boolean;
	error?: unknown;
	onRetry?: () => void;
	retryPending: boolean;
}

export function ResearchParticipationSection({
	organization,
	participateInResearch,
	onToggleResearch,
	loading = false,
	pending = false,
	isError = false,
	error,
	onRetry,
	retryPending,
}: ResearchParticipationSectionProps) {
	return (
		<section className="space-y-4" aria-labelledby="research-heading">
			<div className="space-y-1">
				<h2 id="research-heading" className="text-xl font-semibold">
					Research participation
				</h2>
				<p className="text-sm text-muted-foreground">
					This is optional. Hephaestus works the same whichever you choose.
				</p>
			</div>

			{isError ? (
				<QueryErrorAlert
					title="We could not load your research choice"
					error={error}
					pending={retryPending}
					onRetry={onRetry}
				/>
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
							disabled={loading}
							pending={pending}
							aria-busy={loading || pending}
							aria-describedby="research-summary"
							data-agent-hidden
							data-agent-confirm="Gives or withdraws your consent to research use of your data."
						/>
					</Field>
				</>
			)}
		</section>
	);
}
