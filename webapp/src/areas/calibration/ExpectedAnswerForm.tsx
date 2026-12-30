import { useState } from "react";

import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";

/** The limit on the reason of an expectation. */
const REASON_MAX_LENGTH = 4000;

const NOT_DECIDED = "NOT_DECIDED";
const ANSWERS = [
	{ value: NOT_DECIDED, label: "Not decided" },
	...statusValues(OUTCOME_DEFS).map((value) => ({ value, label: OUTCOME_DEFS[value].label })),
];

export interface ExpectedAnswer {
	/** Absent while nobody has decided. */
	expected?: Outcome;
	reason: string;
}

export interface ExpectedAnswerFormProps {
	/**
	 * The answer that this admin read. Key the form on the test case, the practice and the revision
	 * read, and keep that key while `conflict` is set, so that the draft stays.
	 */
	answer: ExpectedAnswer;
	/**
	 * Who reads the answer and its reason, said beside the field before the admin saves: the other admins of the
	 * workspace who can open the work, or only this admin.
	 */
	sharedWithAdmins: boolean;
	/** What another admin saved after this admin opened the form. The draft is kept beside it. */
	conflict?: ExpectedAnswer;
	pending?: boolean;
	error?: string;
	onSave: (answer: ExpectedAnswer) => void;
	/** Drops the draft and shows the other admin's answer. */
	onUseTheirs?: () => void;
}

/** What a practice must find on a test case, and why. */
export function ExpectedAnswerForm({
	answer,
	sharedWithAdmins,
	conflict,
	pending = false,
	error,
	onSave,
	onUseTheirs,
}: ExpectedAnswerFormProps) {
	const [expected, setExpected] = useState<string>(answer.expected ?? NOT_DECIDED);
	const [reason, setReason] = useState(answer.reason);
	const [submitted, setSubmitted] = useState(false);
	const decided = expected !== NOT_DECIDED;
	const missingReason = decided && reason.trim() === "";
	const dirty = expected !== (answer.expected ?? NOT_DECIDED) || reason !== answer.reason;
	return (
		<form
			className="flex flex-col gap-4"
			aria-label="Expected answer"
			noValidate
			onSubmit={(event) => {
				event.preventDefault();
				setSubmitted(true);
				if (!missingReason && !pending) {
					onSave({
						expected: statusValues(OUTCOME_DEFS).find((value) => value === expected),
						reason: reason.trim(),
					});
				}
			}}
		>
			<AlertRegion>
				{conflict !== undefined && (
					<Alert variant="warning">
						<AlertTitle>Another admin changed this expected answer</AlertTitle>
						<AlertDescription>
							<p>
								Their answer:{" "}
								{conflict.expected === undefined
									? "Not decided"
									: definitionFor(OUTCOME_DEFS, conflict.expected).label}
								{conflict.reason !== "" && <> — {conflict.reason}</>}
							</p>
							<p>Your text is still here. Save again to replace their answer.</p>
						</AlertDescription>
					</Alert>
				)}
				{error !== undefined && (
					<Alert variant="destructive">
						<AlertTitle>Not saved</AlertTitle>
						<AlertDescription>{error}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			<Field>
				<FieldLabel>Expected answer</FieldLabel>
				<Select
					items={ANSWERS}
					value={expected}
					onValueChange={(value) => setExpected(value ?? NOT_DECIDED)}
				>
					<SelectTrigger className="w-full">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Expected answer" />
				</Select>
				<FieldDescription>
					{decided
						? definitionFor(OUTCOME_DEFS, expected).description
						: "Tests of this case are not counted as right or wrong until someone decides."}
				</FieldDescription>
			</Field>
			<Field invalid={submitted && missingReason}>
				<FieldLabel>Reason</FieldLabel>
				<Textarea
					value={reason}
					onValueChange={setReason}
					maxLength={REASON_MAX_LENGTH}
					autoResize
					placeholder="What in the work makes this the right answer?"
				/>
				<FieldDescription>
					{sharedWithAdmins
						? "The admins of this workspace who can open the work can read the answer and this reason."
						: "Only you can read the answer and this reason."}
				</FieldDescription>
				{submitted && missingReason && (
					<FieldError match>Give the reason for this answer.</FieldError>
				)}
			</Field>
			<div className="flex flex-wrap items-center justify-end gap-2">
				{conflict !== undefined && onUseTheirs && (
					<Button type="button" variant="outline" disabled={pending} onClick={onUseTheirs}>
						Use their answer
					</Button>
				)}
				<Button type="submit" pending={pending} disabled={!dirty && conflict === undefined}>
					{pending ? "Saving…" : "Save expected answer"}
				</Button>
			</div>
		</form>
	);
}
