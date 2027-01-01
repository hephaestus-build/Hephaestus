import { useId } from "react";
import { Field, FieldLabel, FieldDescription, FieldError } from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Textarea } from "@/components/ui/textarea";

type Expectation = "SAME" | "NEW";
export interface Answer {
	expectation?: Expectation;
	reason: string;
}
export function reasonProblem(reason: string) {
	const { length } = reason.trim();
	if (length === 0) {
		return "Enter a reason.";
	}
	if (length > 1000) {
		return "Shorten the reason to 1,000 characters or fewer.";
	}
	return null;
}

export function WorkspaceExpectation({
	name,
	disabled,
	answer,
	onChange,
}: {
	name: string;
	disabled: boolean;
	answer: Answer;
	onChange: (answer: Answer) => void;
}) {
	const id = useId();
	const problem = answer.reason.length > 0 ? reasonProblem(answer.reason) : null;
	return (
		<>
			<p>Is the expectation the same? If you are unsure, choose No.</p>
			<RadioGroup<Expectation>
				aria-label={`Is the expectation the same for ${name}?`}
				disabled={disabled}
				value={answer.expectation ?? null}
				onValueChange={(expectation) => onChange({ ...answer, expectation })}
			>
				{(["SAME", "NEW"] as const).map((value) => (
					<Field key={value} orientation="horizontal">
						<RadioGroupItem id={`${id}-${value}`} value={value} />
						<FieldLabel htmlFor={`${id}-${value}`}>{{ SAME: "Yes", NEW: "No" }[value]}</FieldLabel>
					</Field>
				))}
			</RadioGroup>
			<Field invalid={problem !== null}>
				<FieldLabel>Reason for {name}</FieldLabel>
				<FieldDescription>
					Do not name people, because the workspace keeps this reason even after your account is
					deleted.
				</FieldDescription>
				<Textarea
					disabled={disabled}
					value={answer.reason}
					onChange={(event) => onChange({ ...answer, reason: event.target.value })}
				/>
				{problem !== null && <FieldError match>{problem}</FieldError>}
			</Field>
		</>
	);
}
