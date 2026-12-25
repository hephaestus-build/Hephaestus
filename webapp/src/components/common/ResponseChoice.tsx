import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";

export interface ResponseChoiceProps {
	label: string;
	description: string;
	chosen: boolean;
	onChosenChange: (chosen: boolean) => void;
	disabled?: boolean;
}

/** One more choice of a {@link ResponseCommentBand}, which loads it through `LazyResponseChoice`. */
export function ResponseChoice({
	label,
	description,
	chosen,
	onChosenChange,
	disabled = false,
}: ResponseChoiceProps) {
	return (
		<Field orientation="horizontal">
			<Checkbox checked={chosen} onCheckedChange={onChosenChange} disabled={disabled} />
			<FieldContent>
				<FieldLabel>{label}</FieldLabel>
				<FieldDescription>{description}</FieldDescription>
			</FieldContent>
		</Field>
	);
}
