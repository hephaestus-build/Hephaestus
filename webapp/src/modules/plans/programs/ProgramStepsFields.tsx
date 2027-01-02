import { PlusIcon } from "lucide-react";
import { useState } from "react";

import { Button } from "@/components/ui/button";
import { DateInput } from "@/components/ui/date-input";
import {
	Field,
	FieldDescription,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import { type StepRow, newStep } from "./program-form";
import type { PlacedProblems } from "./program-problems";
import { ProgramFieldProblem } from "./ProgramFieldProblem";

const WHEN_OPTIONS = [
	{ value: "DATE", label: "On a date" },
	{ value: "AFTER_DAYS", label: "Some days after the start" },
] satisfies { value: StepRow["when"]; label: string }[];

export interface ProgramStepsFieldsProps {
	/** The start of every field id. A field's id ends in its place in the program. */
	id: string;
	steps: readonly StepRow[];
	problems: PlacedProblems["fields"];
	onAdd: (step: StepRow) => void;
	onChange: (step: StepRow) => void;
	onRemove: (id: string) => void;
}

/** What people reach in a program: each step with its name and its due date. */
export function ProgramStepsFields({
	id,
	steps,
	problems,
	onAdd,
	onChange,
	onRemove,
}: ProgramStepsFieldsProps) {
	const [added, setAdded] = useState<string>();
	const addId = `${id}-steps`;
	return (
		<Field invalid={problems.has("steps")} invalidTint="error">
			{steps.length > 0 && (
				<ol className="space-y-3">
					{steps.map((step, index) => (
						<li key={step.id}>
							<StepFields
								id={`${id}-steps.${step.id}`}
								number={index + 1}
								step={step}
								problems={problems}
								focusOnMount={step.id === added}
								focusAfterRemove={addId}
								onChange={onChange}
								onRemove={onRemove}
							/>
						</li>
					))}
				</ol>
			)}
			<ProgramFieldProblem>{problems.get("steps")}</ProgramFieldProblem>
			<div>
				<Button
					id={addId}
					type="button"
					variant="outline"
					onClick={() => {
						const step = newStep();
						setAdded(step.id);
						onAdd(step);
					}}
				>
					<PlusIcon aria-hidden />
					Add step
				</Button>
			</div>
		</Field>
	);
}

function StepFields({
	id,
	number,
	step,
	problems,
	focusOnMount,
	focusAfterRemove,
	onChange,
	onRemove,
}: {
	id: string;
	number: number;
	step: StepRow;
	problems: PlacedProblems["fields"];
	focusOnMount: boolean;
	focusAfterRemove: string;
	onChange: (step: StepRow) => void;
	onRemove: (id: string) => void;
}) {
	const removeRef = useFocusOnLeave(focusAfterRemove);
	const nameProblem = problems.get(`steps.${step.id}.name`);
	const whenProblem = problems.get(`steps.${step.id}.when`);
	return (
		<FieldSet className="rounded-lg border p-4">
			<div className="flex items-center justify-between gap-2">
				<FieldLegend variant="label" className="mb-0">
					Step {number}
				</FieldLegend>
				<Button
					ref={removeRef}
					type="button"
					variant="ghost"
					size="sm"
					aria-label={`Remove step ${number}`}
					onClick={() => onRemove(step.id)}
				>
					Remove
				</Button>
			</div>
			<FieldGroup>
				<Field invalid={nameProblem !== undefined}>
					<FieldLabel>What people reach</FieldLabel>
					<Input
						id={`${id}.name`}
						// oxlint-disable-next-line jsx-a11y/no-autofocus -- The reader just added this row to fill it in.
						autoFocus={focusOnMount}
						value={step.name}
						onChange={(event) => onChange({ ...step, name: event.target.value })}
					/>
					<ProgramFieldProblem>{nameProblem}</ProgramFieldProblem>
				</Field>
				<div className="grid gap-4 sm:grid-cols-2">
					<Field>
						<FieldLabel htmlFor={`${id}.kind`}>Due</FieldLabel>
						<Select
							id={`${id}.kind`}
							items={WHEN_OPTIONS}
							value={step.when}
							onValueChange={requireSelection((when) => onChange({ ...step, when }))}
						>
							<SelectTrigger className="w-full">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="Due" />
						</Select>
					</Field>
					{step.when === "DATE" ? (
						<Field invalid={whenProblem !== undefined}>
							<FieldLabel>Due date</FieldLabel>
							<DateInput
								firstSegmentId={`${id}.when`}
								value={step.dueOn || null}
								onValueChange={(dueOn) => onChange({ ...step, dueOn: dueOn ?? "" })}
							/>
							<ProgramFieldProblem>{whenProblem}</ProgramFieldProblem>
						</Field>
					) : (
						<Field invalid={whenProblem !== undefined}>
							<FieldLabel>Days after the start</FieldLabel>
							<NumberInput
								value={step.dueAfterDays}
								onValueChange={(dueAfterDays) => onChange({ ...step, dueAfterDays })}
							>
								<NumberInputControl id={`${id}.when`} />
							</NumberInput>
							<FieldDescription>
								Counts from the first day of the program. If a person joins the workspace or the
								program later, it counts from that day.
							</FieldDescription>
							<ProgramFieldProblem>{whenProblem}</ProgramFieldProblem>
						</Field>
					)}
				</div>
			</FieldGroup>
		</FieldSet>
	);
}
