import { cn } from "cn";
import { CircleHelpIcon, CircleSlashIcon } from "lucide-react";
import { useId, useState, type ReactElement, type ReactNode } from "react";

import { ShareBar } from "@/components/patterns/metrics/ShareBar";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FeedbackResponseForm } from "@/components/practice-vocabulary/FeedbackResponseForm";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { InlineLink } from "@/components/ui/inline-link";
import { LazyEvidenceExcerpt } from "@/integrations/citations/evidence-scope";
import type { EvidenceState } from "@/integrations/citations/readers";
import { formatNumber } from "@/lib/numbers";
import { andList, hasText } from "@/lib/text";

import {
	measuredText,
	type Criterion,
	type Evaluation,
	type PictureCheck,
	type PictureWorkflow,
} from "./picture";
import { EVALUATOR_DEFS, INCONCLUSIVE_REASONS, READING_DEFS } from "./picture-defs";
import {
	BELOW,
	basisText,
	FindingList,
	Heading,
	OptionLine,
	optionParts,
	type Level,
} from "./picture-parts";

export interface CheckDetailProps {
	check: PictureCheck;
	workflow: Pick<PictureWorkflow, "name" | "version">;
	/**
	 * Each cited place, as the server released it to this reader. A place that the reader may not open
	 * arrives as unavailable and shows one sentence.
	 */
	evidence: readonly EvidenceState[];
	/** The level of the question. The titles of the parts take the next level. */
	level?: 2 | 3;
	workflowLink?: ReactElement;
	findingLink?: (finding: PictureCheck["findings"][number]) => ReactElement | undefined;
	/** Absent where the reader cannot disagree. */
	disagreement?: {
		/** The reader's own disagreement that stands, with the note that they wrote. */
		standing?: { note?: string };
		pending?: boolean;
		onDisagree: (note: string | undefined) => void;
		onTakeBack: () => void;
	};
}

/**
 * One Check, opened: the answer among its alternatives, the evidence in the tool's own look, what
 * was not read, and how the answer came to stand.
 *
 * **Use it** where a person opens one answer: from a Review, a Finding or a practice profile.
 * **Not for** all answers to one question: use `WorkflowPicture` with its Review.
 *
 * The parts are an ordered list with a title each. The answer has a word, not only a mark. A share
 * that a model gave is named "The model’s own estimate". A failure to answer says nothing about the work.
 */
export function CheckDetail({
	check,
	workflow,
	evidence,
	level = 2,
	workflowLink,
	findingLink,
	disagreement,
}: CheckDetailProps) {
	const id = useId();
	const { criterion, outcome } = check;
	const sub = BELOW[level];
	const stated = check.evaluations.at(-1)?.by;
	const standing = howItStands(check);
	return (
		<article aria-labelledby={id} className="@container min-w-0 space-y-6">
			<header className="space-y-1">
				<p className="text-xs text-muted-foreground">
					Check ·{" "}
					<InlineLink tone="muted" render={workflowLink}>
						{workflow.name}
					</InlineLink>
					{workflow.version !== undefined && <> · Version {formatNumber(workflow.version)}</>}
				</p>
				<Heading level={level} id={id} className="text-lg font-semibold text-balance">
					{criterion.question}
				</Heading>
				<p className="text-sm text-muted-foreground">About {check.subject}</p>
			</header>
			<ol aria-label="This Check" className="space-y-6">
				<Part title="Answer" level={sub}>
					<Answer criterion={criterion} outcome={outcome} />
					{hasText(check.explanation) &&
						(stated ? (
							<Stated by={stated} text={check.explanation} />
						) : (
							<p className="text-sm">{check.explanation}</p>
						))}
					<DescriptionList variant="compact" size="sm">
						{hasText(criterion.appliesWhen) && (
							<DescriptionListRow label="Applies when">{criterion.appliesWhen}</DescriptionListRow>
						)}
						{hasText(criterion.expectedOf) && (
							<DescriptionListRow label="Expected of">{criterion.expectedOf}</DescriptionListRow>
						)}
						<DescriptionListRow label="Basis">{basisText(criterion.basis)}</DescriptionListRow>
					</DescriptionList>
				</Part>
				{check.findings.length > 0 && (
					<Part title="Findings" level={sub}>
						<FindingList findings={check.findings} findingLink={findingLink} empty="" />
					</Part>
				)}
				<Part title="Evidence" level={sub}>
					{evidence.length === 0 ? (
						<p className="text-sm text-muted-foreground">No passage is cited.</p>
					) : (
						<ul aria-label="Cited places" className="space-y-3">
							{evidence.map((state, index) => (
								<li key={index}>
									<LazyEvidenceExcerpt state={state} />
								</li>
							))}
						</ul>
					)}
				</Part>
				<Part title="Not read" level={sub}>
					{check.notRead.length === 0 ? (
						<p className="text-sm text-muted-foreground">
							Everything that this Check asks for was read.
						</p>
					) : (
						<ul className="space-y-1 text-sm">
							{check.notRead.map((item) => (
								<li key={item.name}>
									<span className="font-medium">{item.name}</span>: {item.reason}
								</li>
							))}
						</ul>
					)}
				</Part>
				<Part title="How this was answered" level={sub}>
					<ol className="space-y-3 text-sm">
						{check.read.length > 0 && <li>The step read: {andList.format(check.read)}.</li>}
						{check.evaluations.map((evaluation, index) => (
							<li key={index}>
								<Evaluated
									evaluation={evaluation}
									criterion={criterion}
									look={check.evaluations.length > 1 ? lookOf(index) : undefined}
								/>
							</li>
						))}
						{hasText(standing) && <li>{standing}</li>}
					</ol>
				</Part>
			</ol>
			{disagreement && <Disagreement {...disagreement} />}
		</article>
	);
}

function Part({ title, level, children }: { title: string; level: Level; children: ReactNode }) {
	const id = useId();
	return (
		<li className="min-w-0">
			<section aria-labelledby={id} className="space-y-3">
				<Heading level={level} id={id} className="text-sm font-semibold text-muted-foreground">
					{title}
				</Heading>
				{children}
			</section>
		</li>
	);
}

function Answer({
	criterion,
	outcome,
}: {
	criterion: Criterion;
	outcome: PictureCheck["outcome"];
}) {
	const id = useId();
	return (
		<div className="space-y-2">
			{outcome.status === "NOT_APPLICABLE" && (
				<p className="flex items-center gap-1.5 text-sm font-semibold">
					<CircleSlashIcon aria-hidden className="size-4 text-muted-foreground" />
					Does not apply
				</p>
			)}
			{outcome.status === "INCONCLUSIVE" && (
				<div className="space-y-1 text-sm">
					<p className="flex items-center gap-1.5 font-semibold">
						<CircleHelpIcon aria-hidden className="size-4 text-muted-foreground" />
						Could not determine
					</p>
					<p className="text-muted-foreground">
						{INCONCLUSIVE_REASONS[outcome.reason]} This says nothing about the reviewed work.
					</p>
				</div>
			)}
			{criterion.form !== "MEASUREMENT" && (
				<p id={id} className="text-xs text-muted-foreground">
					What each answer means
				</p>
			)}
			{criterion.form === "MEASUREMENT" ? (
				<>
					{"measured" in outcome && (
						<p className="text-lg font-semibold tabular-nums">
							{measuredText(outcome.measured, criterion.unit)}
						</p>
					)}
					<p className="text-xs text-muted-foreground">{criterion.method}</p>
				</>
			) : (
				<ul aria-labelledby={id} className="text-sm text-muted-foreground">
					{criterion.options.map((option) => {
						const given = "answer" in outcome && outcome.answer === option.key;
						return (
							<li
								key={option.key}
								className={cn(
									"rounded-md border border-transparent px-3 py-1.5",
									given && "border-border bg-card text-foreground",
								)}
							>
								{given && (
									<Badge variant="default" size="xs" className="me-2">
										The answer
									</Badge>
								)}
								<OptionLine option={option} />
							</li>
						);
					})}
				</ul>
			)}
		</div>
	);
}

const STATED: Record<Evaluation["by"], string> = {
	MODEL: "What the model stated",
	RULE: "What the rule stated",
	TOOL: "What the tool stated",
};

/** The explanation, under the name of who gave it. It is a statement, and the evidence is the proof. */
function Stated({ by, text }: { by: Evaluation["by"]; text: string }) {
	return (
		<figure className="space-y-1 text-sm">
			<figcaption className="text-xs text-muted-foreground">{STATED[by]}</figcaption>
			<blockquote className="border-s-2 ps-3" dir="auto">
				{text}
			</blockquote>
			{by === "MODEL" && (
				<p className="text-xs text-muted-foreground">
					A model can be wrong. Compare this with the evidence.
				</p>
			)}
		</figure>
	);
}

function sameAnswer(evaluation: Evaluation, outcome: PictureCheck["outcome"]) {
	if (evaluation.status !== outcome.status) {
		return false;
	}
	if ("answer" in outcome) {
		return evaluation.answer === outcome.answer;
	}
	if ("measured" in outcome) {
		const { value, of } = outcome.measured;
		return evaluation.measured?.value === value && evaluation.measured.of === of;
	}
	return true;
}

/**
 * How the answer came to stand, from the answers themselves. A Check without an answer says why in
 * its answer, and a list that does not agree with the answer gets no sentence.
 */
function howItStands({ outcome, evaluations }: PictureCheck) {
	const [first, ...more] = evaluations;
	if (!first) {
		return "No rule, tool or model gave an answer.";
	}
	if (outcome.status === "INCONCLUSIVE" || !evaluations.every((one) => sameAnswer(one, outcome))) {
		return;
	}
	if (more.length > 0) {
		return "A second look tried to refute the answer and gave the same answer.";
	}
	if (first.by === "RULE") {
		return "A rule answered from facts of the work.";
	}
	if (first.by === "TOOL") {
		return hasText(first.name) ? `The tool ${first.name} answered.` : "A tool answered.";
	}
	return "No second look was asked for this answer.";
}

const LOOKS = ["First look", "Second look"];
const lookOf = (index: number) => LOOKS[index] ?? `Look ${formatNumber(index + 1)}`;

function Evaluated({
	evaluation,
	criterion,
	look,
}: {
	evaluation: Evaluation;
	criterion: Criterion;
	look?: string;
}) {
	const options = criterion.form === "MEASUREMENT" ? [] : criterion.options;
	const option = options.find(({ key }) => key === evaluation.answer);
	const reading = option?.readsAs && definitionFor(READING_DEFS, option.readsAs, undefined);
	const source = [evaluation.name, evaluation.version].filter(hasText).join(" · ");
	return (
		<div className="space-y-2">
			<p className="flex flex-wrap items-center gap-x-2 gap-y-1">
				<StatusBadge def={definitionFor(EVALUATOR_DEFS, evaluation.by)} size="xs" />
				{look !== undefined && <span className="font-medium">{look}</span>}
				{hasText(source) && <span className="text-xs text-muted-foreground">{source}</span>}
			</p>
			<p>
				{evaluation.status === "NOT_APPLICABLE" && "Said that the question does not apply."}
				{evaluation.status === "INCONCLUSIVE" && "Gave no answer."}
				{evaluation.status === "REFUSED" && "Declined to answer."}
				{evaluation.status === "ANSWERED" && (
					<>
						Answered:{" "}
						<span className="inline-flex items-center gap-1 font-medium">
							{reading && <reading.icon aria-hidden className={cn("size-3.5", reading.tone)} />}
							{criterion.form === "MEASUREMENT"
								? evaluation.measured && measuredText(evaluation.measured, criterion.unit)
								: (option?.label ?? evaluation.answer)}
						</span>
					</>
				)}
			</p>
			{evaluation.estimate && (
				<div className="space-y-1">
					<p className="text-xs text-muted-foreground">
						The model’s own estimate. It is not proof that the answer is right.
					</p>
					<ShareBar
						asShare
						label="The model’s own estimate"
						parts={optionParts(options, evaluation.estimate)}
					/>
				</div>
			)}
		</div>
	);
}

function Disagreement({
	standing,
	pending = false,
	onDisagree,
	onTakeBack,
}: NonNullable<CheckDetailProps["disagreement"]>) {
	const [writing, setWriting] = useState(false);
	if (standing) {
		return (
			<div className="space-y-2 text-sm">
				<p className="font-medium">You disagree with this answer.</p>
				{hasText(standing.note) && <q className="block text-muted-foreground">{standing.note}</q>}
				<Button variant="outline" size="sm" pending={pending} onClick={onTakeBack}>
					Take back
				</Button>
			</div>
		);
	}
	return writing ? (
		<div className="space-y-2">
			<FeedbackResponseForm
				name="Why you disagree"
				label="Why do you disagree?"
				placeholder="Note (optional)"
				submitLabel="Save disagreement"
				adminsCanRead={false}
				pending={pending}
				onSave={(note) => onDisagree(note.trim() || undefined)}
				onCancel={() => setWriting(false)}
			/>
			<p className="text-xs text-muted-foreground">
				Everyone who can read this work can read what you write here.
			</p>
		</div>
	) : (
		<Button variant="outline" size="sm" onClick={() => setWriting(true)}>
			I disagree
		</Button>
	);
}
