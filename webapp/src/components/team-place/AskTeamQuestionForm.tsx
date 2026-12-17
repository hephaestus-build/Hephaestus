import { type SubmitEvent, useId, useState } from "react";

import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { formatNumber } from "@/lib/numbers";

/** The server's limit on a question, in characters as a person counts them: an emoji is one. */
export const QUESTION_MAX_LENGTH = 4000;

/**
 * The question's length as the server counts it: code points, not UTF-16 units. The field has no `maxLength`, which
 * counts units and would cut a question that the server takes.
 */
export function questionLength(text: string): number {
	// oxlint-disable-next-line typescript/no-misused-spread -- The server counts code points, so this counts them too, also inside an emoji.
	return [...text.trim()].length;
}

type TextProblem = "MISSING" | "TOO_LONG";

function textProblem(text: string): TextProblem | undefined {
	const length = questionLength(text);
	if (length === 0) {
		return "MISSING";
	}
	return length > QUESTION_MAX_LENGTH ? "TOO_LONG" : undefined;
}

function textProblemText(problem: TextProblem, text: string): string {
	return problem === "MISSING"
		? "Write your question."
		: `${formatNumber(questionLength(text))} of ${formatNumber(QUESTION_MAX_LENGTH)} characters. Shorten your question.`;
}

/**
 * Why the last question was not posted. `TOO_MANY`: Hephaestus has not answered the member's earlier questions yet,
 * and `detail` is the server's own sentence. `INVALID`: the server refused the text itself. The form already refuses
 * empty and too long text, so this is text with no character that a reader sees, such as only zero-width spaces.
 * `REFUSED`: the server takes no question from this member here. It does not say why: the member can have left the
 * team, the version can have ended, or the server answers no questions.
 * `FAILED`: no answer arrived, so the question may be posted. The same Ask sends the same request again, which the
 * server never stores twice.
 */
export type AskQuestionError =
	| { kind: "TOO_MANY"; detail?: string }
	| { kind: "INVALID" }
	| { kind: "REFUSED" }
	| { kind: "FAILED" };

const TOO_MANY_FALLBACK =
	"Hephaestus has not answered your earlier questions yet. Ask again when it has answered one.";

function errorText(error: AskQuestionError): string {
	switch (error.kind) {
		case "TOO_MANY": {
			return error.detail ?? TOO_MANY_FALLBACK;
		}
		case "INVALID": {
			return "Your question was not posted. Write it with letters or other characters that a reader can see.";
		}
		case "REFUSED": {
			return "Your question was not posted. Hephaestus cannot take questions from you in this discussion.";
		}
		case "FAILED": {
			return "We could not confirm that your question was posted. Try again.";
		}
	}
}

/** Who reads the question, and where it goes. It shows before every Ask, not only before the first. */
export const QUESTION_AUDIENCE =
	"All current members of this team can read your question, your name and the answer, also members who join later. Hephaestus sends your question to the AI model that this workspace uses, even if you turned off AI in your settings.";

export interface AskTeamQuestionFormProps {
	/** What the member typed. The page holds it, so a failed Ask never clears it. */
	text: string;
	onTextChange: (text: string) => void;
	/** The member's explicit Ask, the only write. It gets the text without the spaces around it. */
	onAsk: (text: string) => void;
	/** An Ask is in flight. The text stays as sent until it answers. */
	pending?: boolean;
	error?: AskQuestionError;
}

/**
 * A member asks Hephaestus about the review in its discussion. The question goes into the discussion under the
 * member's name, and Hephaestus answers there later. Nothing is posted until the member presses Ask.
 */
export function AskTeamQuestionForm({
	text,
	onTextChange,
	onAsk,
	pending = false,
	error,
}: AskTeamQuestionFormProps) {
	const [attempted, setAttempted] = useState(false);
	const problem = attempted ? textProblem(text) : undefined;
	const id = useId();

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (pending) {
			return;
		}
		setAttempted(true);
		if (textProblem(text) !== undefined) {
			return;
		}
		onAsk(text.trim());
	}

	return (
		<form aria-labelledby={`${id}-title`} className="flex flex-col gap-3" onSubmit={submit}>
			<h3 id={`${id}-title`} className="text-sm font-semibold">
				Ask Hephaestus
			</h3>
			<Field invalid={problem !== undefined}>
				<FieldLabel>Your question</FieldLabel>
				<Textarea
					value={text}
					onChange={(event) => onTextChange(event.target.value)}
					readOnly={pending}
					rows={3}
					aria-describedby={`${id}-audience`}
				/>
				{problem !== undefined && <FieldError match>{textProblemText(problem, text)}</FieldError>}
			</Field>
			<p id={`${id}-audience`} className="text-sm text-muted-foreground">
				{QUESTION_AUDIENCE}
			</p>
			{error !== undefined && !pending && (
				<Alert variant="destructive">
					<AlertDescription>{errorText(error)}</AlertDescription>
				</Alert>
			)}
			<Button
				type="submit"
				className="w-fit"
				pending={pending}
				data-agent-confirm="Posts your question under your name. Every current member of the team reads it, and Hephaestus sends it to the workspace's AI model."
			>
				{pending ? "Asking…" : "Ask"}
			</Button>
		</form>
	);
}
