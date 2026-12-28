import { type SubmitEvent, useId, useState } from "react";

import {
	TEAM_DECISION_STATE_DEFS,
	type TeamDecisionState,
} from "@/areas/workspaces/vocabulary/team-decision-state-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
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
import { formatDateTime } from "@/lib/dates";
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

/**
 * A character that shows something: the server's rule for a person's own words. A space, a control or format character,
 * a default-ignorable code point, such as a variation selector, and the Braille blank show nothing alone.
 */
const VISIBLE = /[^\s\p{Z}\p{Cc}\p{Cf}\p{Cs}\p{Default_Ignorable_Code_Point}\u2800]/u;

/** A note counts only with the member's own words: the template's headings alone are not a note. */
function noteProblem(note: string): NoteProblem | undefined {
	const trimmed = note.trim();
	if (noteLength(trimmed) > NOTE_MAX_LENGTH) {
		return "TOO_LONG";
	}
	const ownWords = trimmed
		.split("\n")
		.filter((line) => !TEMPLATE_HEADINGS.some((heading) => line.trim() === heading))
		.join("");
	return VISIBLE.test(ownWords) ? undefined : "MISSING";
}

/**
 * Why the last Record did not save. `SUPERSEDED`: the decision changed between the last read and Record, and the page
 * has read it again. `BUSY`: another change to the team's decisions was in progress, and the same Record can succeed
 * now. `UNAVAILABLE`: the problem, its version or its practice is gone, or the member may no longer read it, and the
 * form does not say which.
 */
export type RecordDecisionError = "SUPERSEDED" | "BUSY" | "UNAVAILABLE" | "FAILED";

const ERROR_TEXT: Readonly<Record<RecordDecisionError, string>> = {
	SUPERSEDED: "Someone recorded a newer decision. Check it, then record yours again.",
	BUSY: "Another change is in progress. Try again.",
	UNAVAILABLE: "This problem is no longer available, so a decision cannot be recorded on it.",
	FAILED: "Your decision was not recorded. Try again.",
};

/**
 * Why Record waits, though the form is complete. `ANOTHER_RECORD`: the page records one decision at a time, and another
 * is in flight. `READING`: the decision that this form replaces is being read again. `READ_FAILED`: that read failed,
 * so the decision that the page shows may be an old one. In each case a Record would name a decision that may be old.
 */
export type RecordHold = "ANOTHER_RECORD" | "READING" | "READ_FAILED";

const HOLD_TEXT: Readonly<Record<RecordHold, string>> = {
	ANOTHER_RECORD: "Another decision is being recorded. Record this one when that is done.",
	READING: "Reading the team’s latest decision. You can record when it has loaded.",
	READ_FAILED: "The team’s decisions could not load. Retry them, then record yours.",
};

/** What the member has chosen and typed. The page holds it, so a read that fails or runs again never clears it. */
export interface RecordDraft {
	state: TeamDecisionState;
	note: string;
}

export interface RecordedDecision extends RecordDraft {
	/** The decision that the page shows now, which this record replaces. A newer one makes the server refuse this one. */
	supersedesId?: string;
}

export interface RecordTeamDecisionFormProps {
	/** The problem the decision is about, as the review stated it. */
	problemSummary: string;
	/** The team project whose current members read the record, by its name without "Team". */
	teamName: string;
	draft: RecordDraft;
	onDraftChange: (draft: RecordDraft) => void;
	/**
	 * The decision that the page shows for the problem now, which a record replaces. It follows every read, so the
	 * member always sees what they replace, and Record names it.
	 */
	replaces?: { id: string; decidedAt: Date };
	/**
	 * The answer leaves the team a real choice, so the note shows the prompt as its placeholder, and "Use the template"
	 * fills an empty note with the template or adds it below the member's words. The template records nothing and
	 * removes nothing.
	 */
	prompt?: boolean;
	/** The member's explicit Record, the only write. */
	onRecord: (decision: RecordedDecision) => void;
	/** This form's Record request is in flight. Its note and state stay as sent, so no edit is lost when it succeeds. */
	pending?: boolean;
	/** Record waits, and the form says why. While another Record is in flight, the fields also stay as they are. */
	hold?: RecordHold;
	recordError?: RecordDecisionError;
}

/**
 * A member records a team decision on one problem: a state and one note in their own words, which every state needs.
 * Nothing is written until they press Record. The template only fills the note.
 */
export function RecordTeamDecisionForm({
	problemSummary,
	teamName,
	draft,
	onDraftChange,
	replaces,
	prompt = false,
	onRecord,
	pending = false,
	hold,
	recordError,
}: RecordTeamDecisionFormProps) {
	const { state, note } = draft;
	// A Record names the note and state that were shown when it was sent, so they hold still while any Record runs.
	const readOnly = pending || hold === "ANOTHER_RECORD";
	const [attempted, setAttempted] = useState(false);
	const problem = attempted ? noteProblem(note) : undefined;
	const id = useId();

	/** The one rule: only the member's own typing removes a character of their note. The template fills or adds, never replaces. */
	function addTemplate() {
		onDraftChange({ ...draft, note: note === "" ? TEMPLATE : `${note}\n\n${TEMPLATE}` });
	}

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		// A press of Enter in a field submits a form whose button waits, too.
		if (pending || hold !== undefined) {
			return;
		}
		setAttempted(true);
		if (noteProblem(note) !== undefined) {
			return;
		}
		onRecord({ state, note: note.trim(), supersedesId: replaces?.id });
	}

	return (
		<form aria-label="Record a team decision" className="flex flex-col gap-4" onSubmit={submit}>
			<p className="text-sm text-foreground" dir="auto">
				{problemSummary}
			</p>
			<p className="text-sm text-muted-foreground">
				{replaces === undefined
					? "First decision for this problem"
					: `Replaces the decision from ${formatDateTime(replaces.decidedAt)}`}
			</p>
			<FieldSet>
				<FieldLegend variant="label">Decision</FieldLegend>
				<RadioGroup<TeamDecisionState>
					value={state}
					readOnly={readOnly}
					onValueChange={(chosen) => onDraftChange({ ...draft, state: chosen })}
				>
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
					onChange={(event) => onDraftChange({ ...draft, note: event.target.value })}
					placeholder={prompt ? PROMPT : undefined}
					readOnly={readOnly}
					rows={4}
				/>
				{problem !== undefined && <FieldError match>{noteProblemText(problem, note)}</FieldError>}
			</Field>
			{prompt && (
				<Button
					type="button"
					variant="outline"
					size="sm"
					className="w-fit"
					disabled={readOnly}
					onClick={addTemplate}
				>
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
				{hold !== undefined && (
					<p id={`${id}-hold`} className="text-sm text-muted-foreground">
						{HOLD_TEXT[hold]}
					</p>
				)}
				<Button
					type="submit"
					className="w-fit aria-disabled:opacity-50"
					pending={pending}
					disabled={hold !== undefined}
					focusableWhenDisabled
					aria-describedby={hold === undefined ? undefined : `${id}-hold`}
					data-agent-confirm="Records this decision with your note. Every current member of the team sees it and your name."
				>
					{pending ? "Recording…" : "Record"}
				</Button>
				<p className="text-sm text-muted-foreground">Closing this form discards your note.</p>
			</div>
		</form>
	);
}
