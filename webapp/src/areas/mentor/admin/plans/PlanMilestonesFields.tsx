import { PlusIcon } from "lucide-react";
import { useState } from "react";

import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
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
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";

import { type MilestoneRow, newMilestone } from "./plan-form";
import type { PlacedProblems } from "./plan-problems";
import { PlanFieldProblem } from "./PlanFieldProblem";

const WHEN_OPTIONS = [
	{ value: "DATE", label: "On a date" },
	{ value: "AFTER_JOINING", label: "Some days after a person joined" },
] satisfies { value: MilestoneRow["when"]; label: string }[];

export interface PlanMilestonesFieldsProps {
	/** The start of every field id. A field's id ends in its place in the plan. */
	id: string;
	milestones: readonly MilestoneRow[];
	problems: PlacedProblems["fields"];
	onAdd: (milestone: MilestoneRow) => void;
	onChange: (milestone: MilestoneRow) => void;
	onRemove: (id: string) => void;
}

/** What people reach in a plan: each milestone with its name and its day. */
export function PlanMilestonesFields({
	id,
	milestones,
	problems,
	onAdd,
	onChange,
	onRemove,
}: PlanMilestonesFieldsProps) {
	const [added, setAdded] = useState<string>();
	const addId = `${id}-milestones`;
	return (
		<Field invalid={problems.has("milestones")} invalidTint="error">
			{milestones.length > 0 && (
				<ol className="space-y-3">
					{milestones.map((milestone, index) => (
						<li key={milestone.id}>
							<MilestoneFields
								id={`${id}-milestones.${milestone.id}`}
								number={index + 1}
								milestone={milestone}
								problems={problems}
								focusOnMount={milestone.id === added}
								focusAfterRemove={addId}
								onChange={onChange}
								onRemove={onRemove}
							/>
						</li>
					))}
				</ol>
			)}
			<PlanFieldProblem>{problems.get("milestones")}</PlanFieldProblem>
			<div>
				<Button
					id={addId}
					type="button"
					variant="outline"
					onClick={() => {
						const milestone = newMilestone();
						setAdded(milestone.id);
						onAdd(milestone);
					}}
				>
					<PlusIcon aria-hidden />
					Add milestone
				</Button>
			</div>
		</Field>
	);
}

function MilestoneFields({
	id,
	number,
	milestone,
	problems,
	focusOnMount,
	focusAfterRemove,
	onChange,
	onRemove,
}: {
	id: string;
	number: number;
	milestone: MilestoneRow;
	problems: PlacedProblems["fields"];
	focusOnMount: boolean;
	focusAfterRemove: string;
	onChange: (milestone: MilestoneRow) => void;
	onRemove: (id: string) => void;
}) {
	const removeRef = useFocusOnLeave(focusAfterRemove);
	const nameProblem = problems.get(`milestones.${milestone.id}.name`);
	const whenProblem = problems.get(`milestones.${milestone.id}.when`);
	return (
		<FieldSet className="rounded-lg border p-4">
			<div className="flex items-center justify-between gap-2">
				<FieldLegend variant="label" className="mb-0">
					Milestone {number}
				</FieldLegend>
				<Button
					ref={removeRef}
					type="button"
					variant="ghost"
					size="sm"
					aria-label={`Remove milestone ${number}`}
					onClick={() => onRemove(milestone.id)}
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
						value={milestone.name}
						onChange={(event) => onChange({ ...milestone, name: event.target.value })}
					/>
					<PlanFieldProblem>{nameProblem}</PlanFieldProblem>
				</Field>
				<div className="grid gap-4 sm:grid-cols-2">
					<Field>
						<FieldLabel htmlFor={`${id}.kind`}>When</FieldLabel>
						<Select
							id={`${id}.kind`}
							items={WHEN_OPTIONS}
							value={milestone.when}
							onValueChange={requireSelection((when) => onChange({ ...milestone, when }))}
						>
							<SelectTrigger className="w-full">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="When">
								{WHEN_OPTIONS.map((option) => (
									<SelectItem key={option.value} value={option.value}>
										{option.label}
									</SelectItem>
								))}
							</SelectContent>
						</Select>
					</Field>
					{milestone.when === "DATE" ? (
						<Field invalid={whenProblem !== undefined}>
							<FieldLabel>Date</FieldLabel>
							<DateInput
								id={`${id}.when`}
								value={milestone.date || null}
								onValueChange={(date) => onChange({ ...milestone, date: date ?? "" })}
							/>
							<PlanFieldProblem>{whenProblem}</PlanFieldProblem>
						</Field>
					) : (
						<Field invalid={whenProblem !== undefined}>
							<FieldLabel>Days after joining</FieldLabel>
							<NumberInput
								value={milestone.daysAfterJoining}
								onValueChange={(daysAfterJoining) => onChange({ ...milestone, daysAfterJoining })}
							>
								<NumberInputControl id={`${id}.when`} />
							</NumberInput>
							<FieldDescription>
								For a person who joined before the first day of the plan, it counts from that day.
							</FieldDescription>
							<PlanFieldProblem>{whenProblem}</PlanFieldProblem>
						</Field>
					)}
				</div>
			</FieldGroup>
		</FieldSet>
	);
}
