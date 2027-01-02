import { PlusIcon } from "lucide-react";
import { useState } from "react";

import { statusValues } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import { Field, FieldGroup, FieldLabel, FieldLegend, FieldSet } from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { TimeInput } from "@/components/ui/time-input";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import { type StepRow, type MomentRow, newMoment } from "./program-form";
import type { PlacedProblems } from "./program-problems";
import { stepName, WEEKDAY_LABELS } from "./program-words";
import { ProgramFieldProblem } from "./ProgramFieldProblem";

const SIDE_OPTIONS = [
	{ value: "BEFORE", label: "Before the step" },
	{ value: "ON", label: "On its day" },
	{ value: "AFTER", label: "After the step" },
] satisfies { value: MomentRow["side"]; label: string }[];

const WEEKDAY_OPTIONS = statusValues(WEEKDAY_LABELS).map((value) => ({
	value,
	label: WEEKDAY_LABELS[value],
}));

export interface ProgramMomentsFieldsProps {
	/** The start of every field id. A field's id ends in its place in the program. */
	id: string;
	moments: readonly MomentRow[];
	/** The steps that a moment can be around, as they are in the form now. */
	steps: readonly StepRow[];
	problems: PlacedProblems["fields"];
	onAdd: (moment: MomentRow) => void;
	onChange: (moment: MomentRow) => void;
	onRemove: (id: string) => void;
}

/** The good times to help in a program: around a step, or each week. */
export function ProgramMomentsFields({
	id,
	moments,
	steps,
	problems,
	onAdd,
	onChange,
	onRemove,
}: ProgramMomentsFieldsProps) {
	const [added, setAdded] = useState<string>();
	const addId = `${id}-moments`;
	const add = (type: MomentRow["type"]) => {
		const moment = newMoment(type);
		setAdded(moment.id);
		onAdd(moment);
	};
	return (
		<Field invalid={problems.has("moments")} invalidTint="error">
			{moments.length > 0 && (
				<ol className="space-y-3">
					{moments.map((moment, index) => (
						<li key={moment.id}>
							<MomentFields
								id={`${id}-moments.${moment.id}`}
								number={index + 1}
								moment={moment}
								steps={steps}
								problems={problems}
								focusOnMount={moment.id === added}
								focusAfterRemove={addId}
								onChange={onChange}
								onRemove={onRemove}
							/>
						</li>
					))}
				</ol>
			)}
			<ProgramFieldProblem>{problems.get("moments")}</ProgramFieldProblem>
			<div className="flex flex-wrap gap-2">
				<Button id={addId} type="button" variant="outline" onClick={() => add("AROUND_STEP")}>
					<PlusIcon aria-hidden />
					Add moment around a step
				</Button>
				<Button type="button" variant="outline" onClick={() => add("WEEKLY")}>
					<PlusIcon aria-hidden />
					Add weekly moment
				</Button>
			</div>
		</Field>
	);
}

interface MomentFieldsProps {
	id: string;
	moment: MomentRow;
	problems: PlacedProblems["fields"];
	focusOnMount: boolean;
	onChange: (moment: MomentRow) => void;
}

function MomentFields({
	number,
	steps,
	focusAfterRemove,
	onRemove,
	...fields
}: MomentFieldsProps & {
	number: number;
	steps: readonly StepRow[];
	focusAfterRemove: string;
	onRemove: (id: string) => void;
}) {
	const { id, moment, problems, onChange } = fields;
	const removeRef = useFocusOnLeave(focusAfterRemove);
	const timeProblem = problems.get(`moments.${moment.id}.time`);
	const helpProblem = problems.get(`moments.${moment.id}.help`);
	return (
		<FieldSet className="rounded-lg border p-4">
			<div className="flex items-center justify-between gap-2">
				<FieldLegend variant="label" className="mb-0">
					Moment {number}: {moment.type === "WEEKLY" ? "each week" : "around a step"}
				</FieldLegend>
				<Button
					ref={removeRef}
					type="button"
					variant="ghost"
					size="sm"
					aria-label={`Remove moment ${number}`}
					onClick={() => onRemove(moment.id)}
				>
					Remove
				</Button>
			</div>
			<FieldGroup>
				<div className="grid gap-4 sm:grid-cols-2">
					{moment.type === "WEEKLY" ? (
						<WeekdayField {...fields} />
					) : (
						<AroundStepFields {...fields} steps={steps} />
					)}
					<Field invalid={timeProblem !== undefined}>
						<FieldLabel>Time</FieldLabel>
						<TimeInput
							firstSegmentId={`${id}.time`}
							// The preview and the versions of a program show its times on this clock.
							hourCycle={24}
							value={moment.time || null}
							onValueChange={(time) => onChange({ ...moment, time: time ?? "" })}
						/>
						<ProgramFieldProblem>{timeProblem}</ProgramFieldProblem>
					</Field>
				</div>
				<Field invalid={helpProblem !== undefined}>
					<FieldLabel>What Hephaestus should help with</FieldLabel>
					<Textarea
						id={`${id}.help`}
						value={moment.help}
						onChange={(event) => onChange({ ...moment, help: event.target.value })}
					/>
					<ProgramFieldProblem>{helpProblem}</ProgramFieldProblem>
				</Field>
			</FieldGroup>
		</FieldSet>
	);
}

function WeekdayField({ id, moment, problems, focusOnMount, onChange }: MomentFieldsProps) {
	const problem = problems.get(`moments.${moment.id}.day`);
	return (
		<Field invalid={problem !== undefined}>
			<FieldLabel htmlFor={`${id}.day`}>Day</FieldLabel>
			<Select
				id={`${id}.day`}
				items={WEEKDAY_OPTIONS}
				value={moment.day}
				onValueChange={(day) => onChange({ ...moment, day })}
			>
				{/* oxlint-disable-next-line jsx-a11y/no-autofocus -- The reader just added this row to fill it in. */}
				<SelectTrigger className="w-full" autoFocus={focusOnMount}>
					<SelectValue placeholder="Choose a day" />
				</SelectTrigger>
				<SelectContent aria-label="Day" />
			</Select>
			<ProgramFieldProblem>{problem}</ProgramFieldProblem>
		</Field>
	);
}

function AroundStepFields({
	id,
	moment,
	steps,
	problems,
	focusOnMount,
	onChange,
}: MomentFieldsProps & { steps: readonly StepRow[] }) {
	const stepProblem = problems.get(`moments.${moment.id}.step`);
	const daysProblem = problems.get(`moments.${moment.id}.days`);
	// Two steps can share a key in a draft from the API, and a value can be offered once.
	const options = steps
		.filter((each, index) => steps.findIndex((other) => other.key === each.key) === index)
		.map(({ key }) => ({ value: key, label: stepName(steps, key) }));
	const chosen = options.some(({ value }) => value === moment.step);
	return (
		<>
			<Field invalid={stepProblem !== undefined}>
				<FieldLabel htmlFor={`${id}.step`}>Step</FieldLabel>
				<Select
					id={`${id}.step`}
					items={options}
					value={chosen ? moment.step : null}
					onValueChange={requireSelection((step) => onChange({ ...moment, step }))}
				>
					{/* oxlint-disable-next-line jsx-a11y/no-autofocus -- The reader just added this row to fill it in. */}
					<SelectTrigger className="w-full min-w-0" autoFocus={focusOnMount}>
						<SelectValue
							placeholder={options.length === 0 ? "Add a step first" : "Choose a step"}
						/>
					</SelectTrigger>
					<SelectContent aria-label="Step" />
				</Select>
				<ProgramFieldProblem>{stepProblem}</ProgramFieldProblem>
			</Field>
			<Field>
				<FieldLabel htmlFor={`${id}.side`}>Before or after</FieldLabel>
				<Select
					id={`${id}.side`}
					items={SIDE_OPTIONS}
					value={moment.side}
					onValueChange={requireSelection((side) => onChange({ ...moment, side }))}
				>
					<SelectTrigger className="w-full">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Before or after" />
				</Select>
			</Field>
			{moment.side !== "ON" && (
				<Field invalid={daysProblem !== undefined}>
					<FieldLabel>Number of days</FieldLabel>
					<NumberInput
						min={0}
						value={moment.days}
						onValueChange={(days) => onChange({ ...moment, days })}
					>
						<NumberInputControl id={`${id}.days`} />
					</NumberInput>
					<ProgramFieldProblem>{daysProblem}</ProgramFieldProblem>
				</Field>
			)}
		</>
	);
}
