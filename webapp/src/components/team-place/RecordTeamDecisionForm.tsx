import { type SubmitEvent, useId, useState } from "react";

import { definitionFor } from "@/components/common/status-def";
import {
	TEAM_DECISION_STATE_DEFS,
	type TeamDecisionState,
} from "@/components/practice-vocabulary/team-decision-state-defs";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldLegend,
	FieldSet,
	FieldTitle,
} from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Textarea } from "@/components/ui/textarea";
import { formatNumber } from "@/lib/numbers";

const STATES: readonly TeamDecisionState[] = ["OPEN", "ACTED_ON", "DISMISSED"];

/** The optional prompt, shown only as the note's placeholder and only where the answer leaves a real choice. */
const PROMPT = "What will you try, why, and what would you look for in the next version?";

/** The note template: the prompt's three questions as empty headings. Hephaestus writes no note text. */
const TEMPLATE_HEADINGS = ["Try:", "Why:", "Look for in the next version:"] as const;
const TEMPLATE = TEMPLATE_HEADINGS.join("\n");

/** The server's limit on a decision note. */
const NOTE_MAX_LENGTH = 2000;

type NoteProblem = "MISSING" | "TOO_LONG";

/** The note as the server counts it: the text that Record sends, without the spaces around it. */
function noteLength(note: string): number {
	return note.trim().length;
}

function noteProblemText(problem: NoteProblem, note: string): string {
	return problem === "MISSING"
		? "Write a note: what the team decided and why."
		: `${formatNumber(noteLength(note))} of ${formatNumber(NOTE_MAX_LENGTH)} characters. Shorten the note.`;
}

/** A note counts only with the member's own words: the template's headings alone are not a note. */
function noteProblem(note: string): NoteProblem | undefined {
	const trimmed = note.trim();
	if (noteLength(trimmed) > NOTE_MAX_LENGTH) {
		return "TOO_LONG";
	}
	const ownWords = trimmed
		.split("\n")
		.filter((line) => !TEMPLATE_HEADINGS.some((heading) => line.trim() === heading))
		.join("")
		.trim();
	return ownWords === "" ? "MISSING" : undefined;
}

/**
 * Why the last Record did not save. `SUPERSEDED`: the decision changed since the form opened. `BUSY`: another change
 * to the team's decisions was in progress, and the same Record can succeed now. `UNAVAILABLE`: the problem, its
 * version or its practice is gone, or the member may no longer read it, and the form does not say which.
 */
export type RecordDecisionError = "SUPERSEDED" | "BUSY" | "UNAVAILABLE" | "FAILED";

const ERROR_TEXT: Readonly<Record<RecordDecisionError, string>> = {
	SUPERSEDED: "The decision changed; reload it.",
	BUSY: "Another change is in progress. Try again.",
	UNAVAILABLE: "This problem is no longer available, so a decision cannot be recorded on it.",
	FAILED: "Your decision was not recorded. Try again.",
};

export interface RecordedDecision {
	state: TeamDecisionState;
	note: string;
	/** The record the member saw when the form opened; a newer one makes the server refuse this one. */
	supersedesId?: string;
}

export interface RecordTeamDecisionFormProps {
	/** The problem the decision is about, as the review stated it. */
	problemSummary: string;
	/** The team project whose current members read the record, by its name without "Team". */
	teamName: string;
	/** The state the problem has now, preselected. A new decision starts Open. */
	currentState?: TeamDecisionState;
	/** The current record of the problem when the form opened, if one exists. Later values are ignored. */
	currentRecordId?: string;
	/**
	 * The answer leaves the team a real choice, so the note shows the prompt as its placeholder, and "Use the template"
	 * fills an empty note with the template or adds it below the member's words. The template records nothing and
	 * removes nothing.
	 */
	prompt?: boolean;
	/** The note the form opens with, such as the member's words that a refused Record kept. Later values are ignored. */
	initialNote?: string;
	/** The member's explicit Record, the only write. */
	onRecord: (decision: RecordedDecision) => void;
	/** The Record request is in flight. */
	pending?: boolean;
	recordError?: RecordDecisionError;
}

/**
 * A member records a team decision on one problem: a state and one note in their own words, which every state needs.
 * Nothing is written until they press Record. The template only fills the note. Key the form on the problem, so another problem starts empty.
 */
export function RecordTeamDecisionForm({
	problemSummary,
	teamName,
	currentState = "OPEN",
	currentRecordId,
	prompt = false,
	initialNote = "",
	onRecord,
	pending = false,
	recordError,
}: RecordTeamDecisionFormProps) {
	const [state, setState] = useState<TeamDecisionState>(currentState);
	const [note, setNote] = useState(initialNote);
	const [attempted, setAttempted] = useState(false);
	const problem = attempted ? noteProblem(note) : undefined;
	// Fixed when the form opens: a record that appears later must make the server refuse this one, never be superseded
	// by a member who did not see it.
	const [supersedesId] = useState(currentRecordId);
	const id = useId();

	/** The one rule: only the member's own typing removes a character of their note. The template fills or adds, never replaces. */
	function addTemplate() {
		setNote(note === "" ? TEMPLATE : `${note}\n\n${TEMPLATE}`);
	}

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		setAttempted(true);
		if (noteProblem(note) !== undefined) {
			return;
		}
		onRecord({ state, note: note.trim(), supersedesId });
	}

	return (
		<form aria-label="Record a team decision" className="flex flex-col gap-4" onSubmit={submit}>
			<p className="text-sm text-foreground" dir="auto">
				{problemSummary}
			</p>
			<FieldSet>
				<FieldLegend variant="label">Decision</FieldLegend>
				<RadioGroup<TeamDecisionState> value={state} onValueChange={setState}>
					{STATES.map((value) => {
						const def = definitionFor(TEAM_DECISION_STATE_DEFS, value);
						const optionId = `${id}-${value}`;
						return (
							<FieldLabel key={value} htmlFor={optionId}>
								<Field orientation="horizontal">
									<RadioGroupItem id={optionId} value={value} />
									<FieldContent>
										<FieldTitle>{def.label}</FieldTitle>
										<FieldDescription>{def.description}</FieldDescription>
									</FieldContent>
								</Field>
							</FieldLabel>
						);
					})}
				</RadioGroup>
			</FieldSet>
			<Field invalid={problem !== undefined}>
				<FieldLabel>Note</FieldLabel>
				<Textarea
					value={note}
					onChange={(event) => setNote(event.target.value)}
					placeholder={prompt ? PROMPT : undefined}
					rows={4}
				/>
				{problem !== undefined && <FieldError match>{noteProblemText(problem, note)}</FieldError>}
			</Field>
			{prompt && (
				<Button type="button" variant="outline" size="sm" className="w-fit" onClick={addTemplate}>
					Use the template
				</Button>
			)}
			{recordError !== undefined && (
				<Alert variant="destructive">
					<AlertDescription>{ERROR_TEXT[recordError]}</AlertDescription>
				</Alert>
			)}
			<div className="flex flex-col gap-2">
				<p className="text-sm text-muted-foreground">
					Every current member of Team <bdi>{teamName}</bdi> sees this record and your name on it.
				</p>
				<Button
					type="submit"
					className="w-fit"
					pending={pending}
					data-agent-confirm="Records this decision with your note. Every current member of the team sees it and your name."
				>
					{pending ? "Recording…" : "Record"}
				</Button>
			</div>
		</form>
	);
}
