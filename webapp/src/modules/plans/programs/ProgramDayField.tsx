import { useState } from "react";

import { DateInput } from "@/components/ui/date-input";
import { Field, FieldLabel } from "@/components/ui/field";

import { ProgramFieldProblem } from "./ProgramFieldProblem";

interface ProgramDayFieldProps {
	/** Target of a link from the list of problems. */
	id: string;
	label: string;
	/** An ISO date, or empty. */
	value: string;
	/** What the server found wrong with the saved day. */
	problem: string | undefined;
	onChange: (day: string) => void;
}

/** A day of the program. A half-typed date is no value, so only this field can say that the draft lacks it. */
export function ProgramDayField({ id, label, value, problem, onChange }: ProgramDayFieldProps) {
	const [halfTyped, setHalfTyped] = useState(false);
	// Discard changes can put a whole day back.
	const shown =
		halfTyped && value === ""
			? "This date is not complete, so the draft does not have it."
			: problem;
	return (
		<Field invalid={shown !== undefined}>
			<FieldLabel>{label}</FieldLabel>
			<DateInput
				firstSegmentId={id}
				value={value || null}
				onValueChange={(day) => {
					setHalfTyped(false);
					onChange(day ?? "");
				}}
				onBlur={({ currentTarget, relatedTarget }) => {
					if (!currentTarget.contains(relatedTarget)) {
						setHalfTyped(isHalfTyped(currentTarget));
					}
				}}
			/>
			<ProgramFieldProblem>{shown}</ProgramFieldProblem>
		</Field>
	);
}

function isHalfTyped(date: HTMLElement) {
	const parts = [...date.querySelectorAll<HTMLInputElement>('input[role="spinbutton"]')];
	return parts.some((part) => part.value === "") && parts.some((part) => part.value !== "");
}
