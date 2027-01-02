import { useId } from "react";

import { TimeZoneSelect } from "@/components/patterns/forms/TimeZoneSelect";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { DateInput } from "@/components/ui/date-input";
import { Field, FieldDescription, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { TIME_ZONES } from "@/lib/dates";

import { type ProgramForm, withoutStep } from "./program-form";
import type { PlacedProblems } from "./program-problems";
import { ProgramFieldProblem } from "./ProgramFieldProblem";
import { ProgramMomentsFields } from "./ProgramMomentsFields";
import { ProgramStepsFields } from "./ProgramStepsFields";

export interface ProgramDraftFormProps {
	/** The start of every field id, so a list of problems elsewhere on the page can link to a field. */
	id: string;
	form: ProgramForm;
	problems: PlacedProblems["fields"];
	/** The form differs from the saved draft. */
	changed: boolean;
	/** Somebody else changed the program while this form held unsaved changes. */
	changedElsewhere: boolean;
	/** A save is on its way. */
	pending: boolean;
	/** Another change of the program is on its way, so a save has to wait for its answer. */
	disabled: boolean;
	/** Why the last save did not go through. */
	saveError?: unknown;
	onEdit: (change: (form: ProgramForm) => ProgramForm) => void;
	onSave: () => void;
	onDiscard: () => void;
}

/**
 * The draft of a program. It can be saved with problems, so the form refuses nothing itself: the server
 * checks each saved draft, and its answer shows beside the fields.
 */
export function ProgramDraftForm({
	id,
	form,
	problems,
	changed,
	changedElsewhere,
	pending,
	disabled,
	saveError,
	onEdit,
	onSave,
	onDiscard,
}: ProgramDraftFormProps) {
	const statusId = useId();
	const set = (patch: Partial<ProgramForm>) => onEdit((current) => ({ ...current, ...patch }));
	return (
		<form
			noValidate
			aria-label="Program draft"
			className="space-y-8"
			onSubmit={(event) => {
				event.preventDefault();
				if (!pending && !disabled) {
					onSave();
				}
			}}
		>
			<Section title="What the program is about">
				<FieldGroup>
					<Field invalid={problems.has("name")}>
						<FieldLabel>Name</FieldLabel>
						<Input
							id={`${id}-name`}
							value={form.name}
							onChange={(event) => set({ name: event.target.value })}
						/>
						<ProgramFieldProblem>{problems.get("name")}</ProgramFieldProblem>
					</Field>
					<Field invalid={problems.has("purpose")}>
						<FieldLabel>What people work toward</FieldLabel>
						<Textarea
							id={`${id}-purpose`}
							value={form.purpose}
							onChange={(event) => set({ purpose: event.target.value })}
						/>
						<ProgramFieldProblem>{problems.get("purpose")}</ProgramFieldProblem>
					</Field>
					<div className="grid gap-4 sm:grid-cols-2">
						<Field invalid={problems.has("startsOn")}>
							<FieldLabel>First day</FieldLabel>
							<DateInput
								firstSegmentId={`${id}-startsOn`}
								value={form.startsOn || null}
								onValueChange={(day) => set({ startsOn: day ?? "" })}
							/>
							<ProgramFieldProblem>{problems.get("startsOn")}</ProgramFieldProblem>
						</Field>
						<Field invalid={problems.has("endsOn")}>
							<FieldLabel>Last day</FieldLabel>
							<DateInput
								firstSegmentId={`${id}-endsOn`}
								value={form.endsOn || null}
								onValueChange={(day) => set({ endsOn: day ?? "" })}
							/>
							<ProgramFieldProblem>{problems.get("endsOn")}</ProgramFieldProblem>
						</Field>
					</div>
					<Field invalid={problems.has("timeZone")}>
						<FieldLabel htmlFor={`${id}-timeZone`}>Time zone</FieldLabel>
						<TimeZoneSelect
							id={`${id}-timeZone`}
							value={form.timeZone}
							zones={TIME_ZONES}
							onChange={(timeZone) => set({ timeZone })}
						/>
						<FieldDescription>Every time in this program is in this time zone.</FieldDescription>
						<ProgramFieldProblem>{problems.get("timeZone")}</ProgramFieldProblem>
					</Field>
				</FieldGroup>
			</Section>
			<Section title="Steps" description="What people reach on the way, each with a due date.">
				<ProgramStepsFields
					id={id}
					steps={form.steps}
					problems={problems}
					onAdd={(step) => onEdit((current) => ({ ...current, steps: [...current.steps, step] }))}
					onChange={(step) =>
						onEdit((current) => ({
							...current,
							steps: replaceRow(current.steps, step),
						}))
					}
					onRemove={(row) => onEdit((current) => withoutStep(current, row))}
				/>
			</Section>
			<Section
				title="Moments · not sent yet"
				description="Good times to help, around a step or each week. Hephaestus does not write at these moments yet, and a program works without them."
			>
				<ProgramMomentsFields
					id={id}
					moments={form.moments}
					steps={form.steps}
					problems={problems}
					onAdd={(moment) =>
						onEdit((current) => ({ ...current, moments: [...current.moments, moment] }))
					}
					onChange={(moment) =>
						onEdit((current) => ({ ...current, moments: replaceRow(current.moments, moment) }))
					}
					onRemove={(row) =>
						onEdit((current) => ({
							...current,
							moments: current.moments.filter((moment) => moment.id !== row),
						}))
					}
				/>
			</Section>
			<div className="space-y-3">
				<AlertRegion>
					{changedElsewhere && (
						<Alert variant="warning">
							<AlertTitle>Somebody changed this program while you edited it</AlertTitle>
							<AlertDescription>
								The form shows the program as it is now, with your own changes on top. Nothing of
								yours is saved yet. Check the form, then save the draft again.
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
				{saveError != null && (
					<QueryErrorAlert title="We could not save the draft" error={saveError} />
				)}
				<div className="flex flex-wrap items-center gap-3">
					<Button
						type="submit"
						pending={pending}
						disabled={disabled}
						focusableWhenDisabled
						aria-describedby={statusId}
						data-agent-confirm="Saves the draft of this program. It changes nothing for the people of the program."
					>
						{pending ? "Saving…" : "Save draft"}
					</Button>
					<Button
						type="button"
						variant="outline"
						disabled={!changed || pending}
						focusableWhenDisabled
						onClick={onDiscard}
					>
						Discard changes
					</Button>
					<p id={statusId} aria-live="polite" className="text-sm text-muted-foreground">
						{changed
							? "You have unsaved changes. Save the draft to check it."
							: "The draft is saved. You can save it with problems and finish it later."}
					</p>
				</div>
			</div>
		</form>
	);
}

function replaceRow<Row extends { id: string }>(rows: readonly Row[], next: Row): Row[] {
	return rows.map((row) => (row.id === next.id ? next : row));
}
