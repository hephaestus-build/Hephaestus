import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import { Textarea } from "@/components/ui/textarea";
import { hasText } from "@/lib/text";

import { MAX_DONE_WHEN_LENGTH } from "@/modules/learning/entry/entry-limits";
import { entryFieldId, type EntryFieldsProps } from "@/modules/learning/entry/entry-text";

/** What only an activity has: how someone notices that it worked, and about how long it takes. */
export function ActivityFields({ id, value, onChange, errors }: EntryFieldsProps) {
	return (
		<>
			<Field invalid={hasText(errors.doneWhen)}>
				<FieldLabel>Done when</FieldLabel>
				<Textarea
					id={entryFieldId(id, "doneWhen")}
					ref={(control) => control?.setCustomValidity(errors.doneWhen ?? "")}
					value={value.doneWhen ?? ""}
					onChange={(event) =>
						onChange({
							...value,
							doneWhen: event.target.value === "" ? null : event.target.value,
						})
					}
					maxLength={MAX_DONE_WHEN_LENGTH}
					className="min-h-20"
				/>
				<FieldDescription>How someone notices that it worked.</FieldDescription>
				{hasText(errors.doneWhen) && <FieldError match>{errors.doneWhen}</FieldError>}
			</Field>
			<Field invalid={hasText(errors.minutes)}>
				<FieldLabel>
					<span>
						Minutes <span className="font-normal text-muted-foreground">(optional)</span>
					</span>
				</FieldLabel>
				<NumberInput
					value={value.minutes}
					onValueChange={(minutes) => onChange({ ...value, minutes })}
				>
					<NumberInputControl
						id={entryFieldId(id, "minutes")}
						ref={(control) => control?.setCustomValidity(errors.minutes ?? "")}
						className="w-28"
					/>
				</NumberInput>
				<FieldDescription>About how long it takes.</FieldDescription>
				{hasText(errors.minutes) && <FieldError match>{errors.minutes}</FieldError>}
			</Field>
		</>
	);
}
