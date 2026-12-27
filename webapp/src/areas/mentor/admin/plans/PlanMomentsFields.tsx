import { PlusIcon } from "lucide-react";
import { useState } from "react";

import { statusValues } from "@/components/common/status-def";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Button } from "@/components/ui/button";
import { Field, FieldGroup, FieldLabel, FieldLegend, FieldSet } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";

import { type MilestoneRow, type MomentRow, newMoment } from "./plan-form";
import type { PlacedProblems } from "./plan-problems";
import { milestoneName, WEEKDAY_LABELS } from "./plan-words";
import { PlanFieldProblem } from "./PlanFieldProblem";

const SIDE_OPTIONS = [
	{ value: "BEFORE", label: "Before the milestone" },
	{ value: "ON", label: "On its day" },
	{ value: "AFTER", label: "After the milestone" },
] satisfies { value: MomentRow["side"]; label: string }[];

const WEEKDAY_OPTIONS = statusValues(WEEKDAY_LABELS).map((value) => ({
	value,
	label: WEEKDAY_LABELS[value],
}));

export interface PlanMomentsFieldsProps {
	/** The start of every field id. A field's id ends in its place in the plan. */
	id: string;
	moments: readonly MomentRow[];
	/** The milestones that a moment can be around, as they are in the form now. */
	milestones: readonly MilestoneRow[];
	problems: PlacedProblems["fields"];
	onAdd: (moment: MomentRow) => void;
	onChange: (moment: MomentRow) => void;
	onRemove: (id: string) => void;
}

/** The good times to help in a plan: around a milestone, or each week. */
export function PlanMomentsFields({
	id,
	moments,
	milestones,
	problems,
	onAdd,
	onChange,
	onRemove,
}: PlanMomentsFieldsProps) {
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
								milestones={milestones}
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
			<PlanFieldProblem>{problems.get("moments")}</PlanFieldProblem>
			<div className="flex flex-wrap gap-2">
				<Button id={addId} type="button" variant="outline" onClick={() => add("AROUND_MILESTONE")}>
					<PlusIcon aria-hidden />
					Add moment around a milestone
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
	milestones,
	focusAfterRemove,
	onRemove,
	...fields
}: MomentFieldsProps & {
	number: number;
	milestones: readonly MilestoneRow[];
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
					Moment {number}: {moment.type === "WEEKLY" ? "each week" : "around a milestone"}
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
						<AroundMilestoneFields {...fields} milestones={milestones} />
					)}
					<Field invalid={timeProblem !== undefined}>
						<FieldLabel>Time</FieldLabel>
						<Input
							id={`${id}.time`}
							type="time"
							value={moment.time}
							onChange={(event) => onChange({ ...moment, time: event.target.value })}
						/>
						<PlanFieldProblem>{timeProblem}</PlanFieldProblem>
					</Field>
				</div>
				<Field invalid={helpProblem !== undefined}>
					<FieldLabel>What Hephaestus should help with</FieldLabel>
					<Textarea
						id={`${id}.help`}
						value={moment.help}
						onChange={(event) => onChange({ ...moment, help: event.target.value })}
					/>
					<PlanFieldProblem>{helpProblem}</PlanFieldProblem>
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
				<SelectContent aria-label="Day">
					{WEEKDAY_OPTIONS.map((option) => (
						<SelectItem key={option.value} value={option.value}>
							{option.label}
						</SelectItem>
					))}
				</SelectContent>
			</Select>
			<PlanFieldProblem>{problem}</PlanFieldProblem>
		</Field>
	);
}

function AroundMilestoneFields({
	id,
	moment,
	milestones,
	problems,
	focusOnMount,
	onChange,
}: MomentFieldsProps & { milestones: readonly MilestoneRow[] }) {
	const milestoneProblem = problems.get(`moments.${moment.id}.milestone`);
	const daysProblem = problems.get(`moments.${moment.id}.days`);
	// Two milestones can share a key in a draft from the API, and a value can be offered once.
	const options = milestones
		.filter((each, index) => milestones.findIndex((other) => other.key === each.key) === index)
		.map(({ key }) => ({ value: key, label: milestoneName(milestones, key) }));
	const chosen = options.some(({ value }) => value === moment.milestone);
	return (
		<>
			<Field invalid={milestoneProblem !== undefined}>
				<FieldLabel htmlFor={`${id}.milestone`}>Milestone</FieldLabel>
				<Select
					id={`${id}.milestone`}
					items={options}
					value={chosen ? moment.milestone : null}
					onValueChange={requireSelection((milestone) => onChange({ ...moment, milestone }))}
				>
					{/* oxlint-disable-next-line jsx-a11y/no-autofocus -- The reader just added this row to fill it in. */}
					<SelectTrigger className="w-full min-w-0" autoFocus={focusOnMount}>
						<SelectValue
							placeholder={options.length === 0 ? "Add a milestone first" : "Choose a milestone"}
						/>
					</SelectTrigger>
					<SelectContent aria-label="Milestone">
						{options.map((option) => (
							<SelectItem key={option.value} value={option.value}>
								{option.label}
							</SelectItem>
						))}
					</SelectContent>
				</Select>
				<PlanFieldProblem>{milestoneProblem}</PlanFieldProblem>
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
					<SelectContent aria-label="Before or after">
						{SIDE_OPTIONS.map((option) => (
							<SelectItem key={option.value} value={option.value}>
								{option.label}
							</SelectItem>
						))}
					</SelectContent>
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
					<PlanFieldProblem>{daysProblem}</PlanFieldProblem>
				</Field>
			)}
		</>
	);
}
