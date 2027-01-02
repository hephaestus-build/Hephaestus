import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { TimeInput } from "@/components/ui/time-input";

export const precisionPreviews = {
	"Time Input": (
		<Field>
			<FieldLabel>Weekly summary</FieldLabel>
			<TimeInput defaultValue="09:30" locale="en-US" />
			<FieldDescription>Your local time.</FieldDescription>
		</Field>
	),
};
