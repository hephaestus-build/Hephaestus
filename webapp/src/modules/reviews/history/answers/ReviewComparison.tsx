import {
	CircleCheckIcon,
	CircleDotIcon,
	CirclePlusIcon,
	CircleSlashIcon,
	Undo2Icon,
} from "lucide-react";

import type {
	AnswerChange,
	ComparedAnswer,
	FindingChange,
	FindingChangeKind,
	QuestionComparison,
	ReviewAnswers as Answers,
	ReviewComparison as Comparison,
	WorkflowComparison,
} from "@/api/types.gen";
import type { StatusDef, StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { answerEnd, countOf, resultDef } from "@/domain/reviews/check-answer";
import { ReviewDayTime } from "@/domain/reviews/ReviewDayTime";
import { partOf, resultOfQuestion } from "@/modules/reviews/checks/review-answers";
import { distinctionOf, type SubjectGroup, subjectGroups } from "./subject-groups";

export interface ReviewComparisonProps {
	/** The answers of this review, which name a part of the work by its words. */
	answers: Answers;
	comparison: Comparison;
}

/** In the order in which the page lists them. */
const FINDING_CHANGES: StatusDefs<FindingChangeKind> = {
	NEW: {
		label: "New",
		icon: CirclePlusIcon,
		badgeVariant: "secondary",
		description: "The review before did not have this Finding.",
	},
	RESOLVED: {
		label: "Resolved",
		icon: CircleCheckIcon,
		badgeVariant: "secondary",
		description: "This review no longer found it in the work.",
	},
	WITHDRAWN: {
		label: "Withdrawn",
		icon: Undo2Icon,
		badgeVariant: "secondary",
		description: "A person took this Finding back.",
	},
	STILL_THERE: {
		label: "Still open",
		icon: CircleDotIcon,
		badgeVariant: "secondary",
		description: "Both reviews have this Finding.",
	},
	NOT_CHECKED: {
		label: "Not looked at again",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "It was open before, and this review says nothing about it.",
	},
};

const NO_COUNTERPART: StatusDef = {
	label: "Not checked",
	icon: CircleSlashIcon,
	badgeVariant: "outline",
	description: "This review has no answer about this part of the work.",
};

/**
 * What changed on the work since the review before, closed under one line that counts it. Two
 * workflows can have different reviews before this one, so each such review has its own line.
 */
export function ReviewComparison({ answers, comparison }: ReviewComparisonProps) {
	const subjects = subjectGroups(answers);
	return sinceEach(comparison.workflows).map(({ reviewId, completedAt, findings, questions }) => {
		const time = <ReviewDayTime at={completedAt} />;
		const counts = countsOf(findings, questions);
		const stillOpen = findings.some(({ change }) => !isNews(change));
		if (counts.length === 0 && !stillOpen) {
			return (
				<p key={reviewId} className="text-sm text-muted-foreground">
					Nothing changed since the review of {time}.
				</p>
			);
		}
		return (
			<Collapsible key={reviewId}>
				<CollapsibleSummary>
					<span>
						Since the review of {time}: {counts.length === 0 ? "no changes" : counts.join(" · ")}
					</span>
				</CollapsibleSummary>
				<CollapsibleContent>
					<div className="flex flex-col gap-6 pt-3">
						{findings.length > 0 && <ComparedFindings findings={findings} subjects={subjects} />}
						<ComparedAnswers questions={questions} subjects={subjects} />
					</div>
				</CollapsibleContent>
			</Collapsible>
		);
	});
}

function ComparedFindings({
	findings,
	subjects,
}: {
	findings: readonly FindingChange[];
	subjects: readonly SubjectGroup[];
}) {
	return (
		<section className="flex flex-col gap-2">
			<h2 className="text-sm font-medium">Findings then and now</h2>
			<ul className="flex flex-col divide-y rounded-lg border">
				{Object.entries(FINDING_CHANGES).flatMap(([kind, def]) =>
					findings
						.filter(({ change }) => change === kind)
						.map((finding) => (
							<li key={finding.id} className="flex min-w-0 flex-col items-start gap-1.5 p-3">
								<StatusBadge def={def} wrap />
								<p className="text-sm wrap-anywhere">{finding.statement}</p>
								<p className="text-xs wrap-anywhere text-muted-foreground">
									{[
										finding.kind === "POSITIVE" ? "Strength" : "Problem",
										placeIn(subjects, finding),
									]
										.filter((part) => part !== undefined)
										.join(" · ")}
								</p>
							</li>
						)),
				)}
			</ul>
		</section>
	);
}

function ComparedAnswers({
	questions,
	subjects,
}: {
	questions: readonly ComparedQuestion[];
	subjects: readonly SubjectGroup[];
}) {
	const changed = questions.filter(({ changes }) => changes.length > 0);
	const same = sum(questions, ({ unchanged }) => unchanged);
	return (
		<section className="flex flex-col gap-2">
			<h2 className="text-sm font-medium">Answers then and now</h2>
			{changed.length > 0 && (
				<ul className="flex flex-col divide-y rounded-lg border">
					{changed.map((question) => (
						<li key={question.id} className="flex min-w-0 flex-col gap-3 p-3">
							<div className="flex min-w-0 flex-col gap-0.5">
								<h3 className="text-sm font-medium wrap-anywhere">{question.question}</h3>
								<QuestionNote {...question} />
							</div>
							<ul className="flex flex-col gap-3">
								{question.changes.map((change, index) => (
									// Two requirements of one part can have the same words and no Check of this review.
									<li key={change.checkId ?? index}>
										<ComparedAnswerRow
											change={change}
											place={placeIn(subjects, change)}
											asked={question.askedNow}
										/>
									</li>
								))}
							</ul>
							{question.omitted > 0 && (
								<p className="text-xs text-muted-foreground">
									{countOf(question.omitted, { one: "more change", many: "more changes" })} not
									shown here.
								</p>
							)}
						</li>
					))}
				</ul>
			)}
			<p className="text-xs text-muted-foreground">
				{same === 0
					? "No answer stayed the same."
					: `${countOf(same, { one: "answer", many: "answers" })} stayed the same.`}
			</p>
		</section>
	);
}

function QuestionNote({ askedBefore, askedNow, questionChanged }: QuestionComparison) {
	const note =
		(!askedBefore && "The review before did not ask this question.") ||
		(!askedNow && "This review no longer asks this question.") ||
		(questionChanged && "The question itself changed, which can also change an answer.");
	return note !== false && <p className="text-xs text-muted-foreground">{note}</p>;
}

/** Both answers about one part of the work, each in the words that its own question had. */
function ComparedAnswerRow({
	change,
	place = "The whole work",
	asked,
}: {
	change: AnswerChange;
	place?: string;
	asked: boolean;
}) {
	const { before, after, requirement, endReason } = change;
	const sides = [
		{ when: "Before", def: before === undefined ? undefined : answerDef(before) },
		{ when: "Now", def: after === undefined ? NO_COUNTERPART : answerDef(after) },
	];
	return (
		<div className="flex min-w-0 flex-col gap-1.5">
			<p className="text-xs wrap-anywhere text-muted-foreground">
				{place}
				{requirement !== undefined && (
					<>
						{" · "}Asked for: <q>{requirement}</q>
					</>
				)}
			</p>
			<dl className="flex min-w-0 flex-wrap gap-x-4 gap-y-1.5">
				{sides.map(
					({ when, def }) =>
						def !== undefined && (
							<div key={when} className="flex min-w-0 items-center gap-2">
								<dt className="text-xs text-muted-foreground">{when}</dt>
								<dd className="min-w-0">
									<StatusBadge def={def} wrap />
								</dd>
							</div>
						),
				)}
			</dl>
			{after === undefined && asked && endReason !== undefined && (
				<p className="text-xs text-muted-foreground">{answerEnd(endReason)}</p>
			)}
		</div>
	);
}

function answerDef({ status, label, interpretation, value, total }: ComparedAnswer): StatusDef {
	return resultDef(resultOfQuestion({ status, answer: label, interpretation, value, total }));
}

/** "Comment “Fix this.”": the part of the work, and its words where this review still has an answer on it. */
function placeIn(
	subjects: readonly SubjectGroup[],
	part: Pick<AnswerChange, "partType" | "partKey">,
): string | undefined {
	const name = partOf(part);
	const subject = subjects.find(
		({ partType, partKey }) => partType === part.partType && partKey === part.partKey,
	);
	const distinction = subject && distinctionOf(subject);
	return name === undefined || distinction === undefined ? name : `${name} ${distinction}`;
}

/** A question of one workflow. Two workflows can use the same key. */
interface ComparedQuestion extends QuestionComparison {
	id: string;
}

interface Since {
	reviewId: string;
	completedAt: Date;
	findings: FindingChange[];
	questions: ComparedQuestion[];
}

/** The comparisons by the review before. A workflow that runs on the work for the first time has none. */
function sinceEach(workflows: readonly WorkflowComparison[]): Since[] {
	const since = new Map<string, Since>();
	for (const { key, previous, findings, questions } of workflows) {
		if (previous !== undefined) {
			const one = since.get(previous.reviewId) ?? { ...previous, findings: [], questions: [] };
			since.set(previous.reviewId, one);
			one.findings.push(...findings);
			one.questions.push(
				...questions.map((question) => ({ ...question, id: `${key}/${question.key}` })),
			);
		}
	}
	return [...since.values()];
}

function isNews(change: FindingChangeKind): boolean {
	return change === "NEW" || change === "RESOLVED" || change === "WITHDRAWN";
}

function countsOf(
	findings: readonly FindingChange[],
	questions: readonly QuestionComparison[],
): string[] {
	const found = (kind: FindingChangeKind) =>
		findings.filter(({ change }) => change === kind).length;
	return [
		{ count: found("NEW"), one: "new Finding", many: "new Findings" },
		{ count: found("RESOLVED"), one: "Finding resolved", many: "Findings resolved" },
		{ count: found("WITHDRAWN"), one: "Finding withdrawn", many: "Findings withdrawn" },
		{
			count: sum(questions, ({ changedAnswers }) => changedAnswers),
			one: "answer changed",
			many: "answers changed",
		},
		{
			count: sum(questions, ({ newAnswers }) => newAnswers),
			one: "new answer",
			many: "new answers",
		},
		{
			count: sum(questions, ({ notChecked }) => notChecked),
			one: "answer not checked again",
			many: "answers not checked again",
		},
	]
		.filter(({ count }) => count > 0)
		.map(({ count, ...noun }) => countOf(count, noun));
}

function sum<T>(items: readonly T[], count: (item: T) => number): number {
	return items.reduce((total, item) => total + count(item), 0);
}
