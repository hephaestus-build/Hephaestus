import { useState } from "react";

import type {
	CorrectAnswer,
	DisputeAbout,
	DisputeDecision,
	DisputeDecisionRequest,
} from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldDescription, FieldLabel, FieldLegend, FieldSet } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import { Textarea } from "@/components/ui/textarea";
import { hasText } from "@/lib/text";

import { NO_ANSWER_DEFS } from "@/domain/reviews/check-answer";
import { WORK_READERS_SEE_REASON } from "@/domain/reviews/dispute-readers";
import { Choices } from "./Choices";
import { REASON_MAX_LENGTH } from "./dispute-defs";

/** The limit on DisputeDecisionRequest.statement. */
const STATEMENT_MAX_LENGTH = 255;

export interface DisputedCheck {
	kind: "check";
	/** The options of the question. A measurement has none, and its unit instead. */
	options: readonly { key: string; label: string }[];
	unit?: string;
	/** Whether the value is counted out of a total. */
	hasTotal: boolean;
	/** Whom the answer names. A correction can take people away and name nobody else. */
	people: readonly { id: number; name: string }[];
	/** The Findings that explain the answer and can be wrong with it. */
	findings: readonly { versionId: string; statement: string }[];
}

export interface DisputedFinding {
	kind: "finding";
	/** The version that the admin sees and decides about. */
	versionId: string;
	statement: string;
	/** Whether the statement leaves out a quote that the admin cannot open. Nobody corrects what they cannot read. */
	quoteHidden: boolean;
}

export interface DecisionFormProps {
	/** What the dispute is about, for the accessible name of the form. */
	subject: string;
	about: DisputeAbout;
	target: DisputedCheck | DisputedFinding;
	pending?: boolean;
	onSave: (decision: DisputeDecisionRequest) => void;
	onCancel: () => void;
}

const CHECK_DECISIONS = [
	{ value: "CORRECTED", label: "The reader is right: correct the answer" },
	{ value: "STANDS", label: "The answer stands" },
	{ value: "CRITERION_UNCLEAR", label: "The question can be read both ways" },
] as const satisfies readonly { value: DisputeDecision; label: string }[];

const FINDING_DECISIONS = [
	{ value: "CORRECTED", label: "The reader is right: correct the sentence" },
	{ value: "WITHDRAWN", label: "The reader is right: withdraw the Finding" },
	{ value: "STANDS", label: "The Finding stands" },
] as const satisfies readonly { value: DisputeDecision; label: string }[];

const HIDDEN_QUOTE_DECISIONS = FINDING_DECISIONS.filter(({ value }) => value !== "CORRECTED");

function decisionsAbout(target: DisputedCheck | DisputedFinding) {
	if (target.kind === "check") {
		return CHECK_DECISIONS;
	}
	return target.quoteHidden ? HIDDEN_QUOTE_DECISIONS : FINDING_DECISIONS;
}

/**
 * An admin decides about a dispute, always with a reason. A correction says what is right
 * instead, and it takes the place of the answer until the work changes.
 */
export function DecisionForm({
	subject,
	about,
	target,
	pending = false,
	onSave,
	onCancel,
}: DecisionFormProps) {
	const [decision, setDecision] = useState<DisputeDecision | null>(null);
	const [reason, setReason] = useState("");
	const [correction, setCorrection] = useState<Correction>();
	const corrected = decision === "CORRECTED";
	const complete =
		decision !== null && hasText(reason.trim()) && (!corrected || correction !== undefined);
	return (
		<form
			aria-label={`Decide: ${subject}`}
			className="flex w-full min-w-0 flex-col gap-4 rounded-lg bg-sidebar px-4 py-3"
			onSubmit={(event) => {
				event.preventDefault();
				if (complete) {
					onSave({
						decision,
						reason: reason.trim(),
						...(target.kind === "finding" && { findingVersion: target.versionId }),
						...(corrected && correction),
					});
				}
			}}
		>
			{target.kind === "finding" && target.quoteHidden && (
				<div className="flex flex-col gap-1">
					<p className="font-medium wrap-anywhere">{target.statement}</p>
					<p className="text-sm text-muted-foreground">
						You can’t correct this sentence, because it quotes work that you can’t open.
					</p>
				</div>
			)}
			<Choices<DisputeDecision>
				legend="What is your decision?"
				options={decisionsAbout(target)}
				value={decision}
				onValueChange={(next) => {
					setDecision(next);
					setCorrection(undefined);
				}}
				disabled={pending}
			/>
			{corrected && target.kind === "finding" && (
				<RightSentence statement={target.statement} disabled={pending} onChange={setCorrection} />
			)}
			{corrected && target.kind === "check" && about === "PERSON" && (
				<RightPeople people={target.people} disabled={pending} onChange={setCorrection} />
			)}
			{corrected && target.kind === "check" && about !== "PERSON" && (
				<RightAnswer target={target} disabled={pending} onChange={setCorrection} />
			)}
			<Field>
				<FieldLabel>Reason</FieldLabel>
				<Textarea
					value={reason}
					onChange={(event) => setReason(event.target.value)}
					maxLength={REASON_MAX_LENGTH}
					disabled={pending}
				/>
				<FieldDescription>{WORK_READERS_SEE_REASON}</FieldDescription>
			</Field>
			<div className="flex flex-wrap justify-end gap-2">
				<Button type="button" variant="ghost" disabled={pending} onClick={onCancel}>
					Cancel
				</Button>
				<Button type="submit" pending={pending} disabled={!complete}>
					{pending ? "Saving…" : "Save decision"}
				</Button>
			</div>
		</form>
	);
}

type Correction = Pick<
	DisputeDecisionRequest,
	"answer" | "people" | "statement" | "withdrawnFindings"
>;

interface CorrectionFieldProps {
	disabled: boolean;
	/** Absent while the correction is not complete. */
	onChange: (correction: Correction | undefined) => void;
}

function RightSentence({
	statement,
	disabled,
	onChange,
}: CorrectionFieldProps & { statement: string }) {
	const [text, setText] = useState(statement);
	return (
		<Field>
			<FieldLabel>What is right instead?</FieldLabel>
			<Input
				value={text}
				maxLength={STATEMENT_MAX_LENGTH}
				disabled={disabled}
				autoComplete="off"
				onChange={(event) => {
					const next = event.target.value;
					setText(next);
					const right = next.trim();
					onChange(hasText(right) && right !== statement ? { statement: right } : undefined);
				}}
			/>
		</Field>
	);
}

function RightPeople({
	people,
	disabled,
	onChange,
}: CorrectionFieldProps & { people: DisputedCheck["people"] }) {
	const [kept, setKept] = useState(() => people.map(({ id }) => id));
	return (
		<FieldSet>
			<FieldLegend variant="label">Whom is the answer about?</FieldLegend>
			{people.map(({ id, name }) => (
				<Field key={id} orientation="horizontal">
					<Checkbox
						checked={kept.includes(id)}
						disabled={disabled}
						onCheckedChange={(checked) => {
							const next = checked ? [...kept, id] : kept.filter((other) => other !== id);
							setKept(next);
							onChange(next.length < people.length ? { people: next } : undefined);
						}}
					/>
					<FieldLabel>{name}</FieldLabel>
				</Field>
			))}
		</FieldSet>
	);
}

const VALUE = "value";

function RightAnswer({
	target: { options, unit, hasTotal, findings },
	disabled,
	onChange,
}: CorrectionFieldProps & { target: DisputedCheck }) {
	const [chosen, setChosen] = useState<string | null>(null);
	const [value, setValue] = useState<number | null>(null);
	const [total, setTotal] = useState<number | null>(null);
	const [withdrawn, setWithdrawn] = useState<readonly string[]>([]);
	const choices = [
		...(unit === undefined
			? options.map(({ key, label }) => ({ value: `option:${key}`, label }))
			: [{ value: VALUE, label: "Another value" }]),
		{ value: "NOT_APPLICABLE", label: NO_ANSWER_DEFS.NOT_APPLICABLE.label },
		{ value: "INCONCLUSIVE", label: NO_ANSWER_DEFS.INCONCLUSIVE.label },
	];
	const change = (next: {
		chosen?: string;
		value?: number | null;
		total?: number | null;
		withdrawn?: readonly string[];
	}) => {
		const said = { chosen, value, total, withdrawn, ...next };
		setChosen(said.chosen);
		setValue(said.value);
		setTotal(said.total);
		setWithdrawn(said.withdrawn);
		const answer = answerOf(said.chosen, said.value, hasTotal ? said.total : undefined);
		onChange(answer && { answer, withdrawnFindings: [...said.withdrawn] });
	};
	return (
		<>
			<Choices
				legend="What is the right answer?"
				options={choices}
				value={chosen}
				onValueChange={(next) => change({ chosen: next })}
				disabled={disabled}
			/>
			{chosen === VALUE && (
				<div className="flex flex-wrap gap-4">
					<Field className="w-40">
						<FieldLabel>{unit}</FieldLabel>
						<NumberInput
							value={value}
							disabled={disabled}
							onValueChange={(next) => change({ value: next })}
						>
							<NumberInputControl />
						</NumberInput>
					</Field>
					{hasTotal && (
						<Field className="w-40">
							<FieldLabel>Out of</FieldLabel>
							<NumberInput
								value={total}
								disabled={disabled}
								onValueChange={(next) => change({ total: next })}
							>
								<NumberInputControl />
							</NumberInput>
						</Field>
					)}
				</div>
			)}
			{findings.length > 0 && (
				<FieldSet>
					<FieldLegend variant="label">Which Findings are wrong too?</FieldLegend>
					{findings.map(({ versionId, statement }) => (
						<Field key={versionId} orientation="horizontal">
							<Checkbox
								checked={withdrawn.includes(versionId)}
								disabled={disabled}
								onCheckedChange={(checked) =>
									change({
										withdrawn: checked
											? [...withdrawn, versionId]
											: withdrawn.filter((other) => other !== versionId),
									})
								}
							/>
							<FieldLabel>{statement}</FieldLabel>
						</Field>
					))}
				</FieldSet>
			)}
		</>
	);
}

/** Absent while a part is missing. A total of `undefined` is not asked for. */
function answerOf(
	chosen: string | null,
	value: number | null,
	total: number | null | undefined,
): CorrectAnswer | undefined {
	if (chosen === null) {
		return undefined;
	}
	if (chosen === "NOT_APPLICABLE" || chosen === "INCONCLUSIVE") {
		return { status: chosen };
	}
	if (chosen !== VALUE) {
		return { status: "ANSWERED", optionKey: chosen.slice("option:".length) };
	}
	return value === null || total === null ? undefined : { status: "ANSWERED", value, total };
}
