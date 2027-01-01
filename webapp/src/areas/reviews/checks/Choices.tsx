import { useId } from "react";

import { Field, FieldLabel, FieldLegend, FieldSet } from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";

export interface ChoicesProps<Value extends string> {
	legend: string;
	options: readonly { value: Value; label: string }[];
	/** `null` while nothing is chosen. */
	value: Value | null;
	onValueChange: (value: Value) => void;
	disabled?: boolean;
}

/** One question of a form with its answers, of which one applies. */
export function Choices<Value extends string>({
	legend,
	options,
	value,
	onValueChange,
	disabled,
}: ChoicesProps<Value>) {
	const id = useId();
	return (
		<FieldSet>
			<FieldLegend variant="label">{legend}</FieldLegend>
			<RadioGroup value={value} onValueChange={onValueChange} disabled={disabled}>
				{options.map((option) => (
					<Field key={option.value} orientation="horizontal">
						<RadioGroupItem id={`${id}-${option.value}`} value={option.value} />
						<FieldLabel htmlFor={`${id}-${option.value}`}>{option.label}</FieldLabel>
					</Field>
				))}
			</RadioGroup>
		</FieldSet>
	);
}
