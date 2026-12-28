import { Section } from "@/components/patterns/page/Section";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";

export interface PracticeFeedbackSectionProps {
	practiceFeedbackDeliveryEnabled: boolean;
	onTogglePracticeFeedback: (checked: boolean) => void;
	loading?: boolean;
	pending?: boolean;
}

export function PracticeFeedbackSection({
	practiceFeedbackDeliveryEnabled,
	onTogglePracticeFeedback,
	loading = false,
	pending = false,
}: PracticeFeedbackSectionProps) {
	return (
		<Section title="Practice feedback" size="lg" id="practice-feedback" className="scroll-mt-20">
			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel>Comments on your work</FieldLabel>
					<FieldDescription>
						Let Hephaestus post AI-generated feedback on your pull requests and merge requests in
						all workspaces. Turning this off stops new comments. It does not turn off reviews or
						private feedback.
					</FieldDescription>
				</FieldContent>
				<Switch
					checked={practiceFeedbackDeliveryEnabled}
					// The switch shows the saved value, so it refuses the change and asks for it instead.
					onCheckedChange={(checked, details) => {
						details.cancel();
						onTogglePracticeFeedback(checked);
					}}
					disabled={loading}
					pending={pending}
					aria-busy={loading || pending}
					data-agent-confirm="Turns comments from Hephaestus on your pull requests and merge requests on or off in every workspace."
				/>
			</Field>
		</Section>
	);
}
