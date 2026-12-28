import {
	Ban,
	CheckCircle,
	CircleCheck,
	CircleDashed,
	CircleHelp,
	CircleX,
	Clock,
	Hourglass,
	OctagonPause,
	TriangleAlert,
} from "lucide-react";
import { useState } from "react";
import type { PracticeQuestionAnswer, ResultOutcome, TrialCitation } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { codeCitationLocator } from "@/components/practice-vocabulary/evidence-source-defs";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { Comparison, VersionTest } from "./calibration";
import { SavedWork, SideBySide } from "./CalibrationWork";

const testStatus = {
	queued: {
		label: "Queued",
		description: "Waiting for a place to run.",
		icon: Hourglass,
		badgeVariant: "secondary",
	},
	running: {
		label: "Running",
		description: "The test is in progress.",
		icon: Clock,
		badgeVariant: "secondary",
	},
	finished: {
		label: "Finished",
		description: "The test finished.",
		icon: CheckCircle,
		badgeVariant: "outline",
	},
	blocked: {
		label: "Blocked",
		description: "The test could not run.",
		icon: Ban,
		badgeVariant: "warning",
	},
	incomplete: {
		label: "Incomplete",
		description: "The test gave no answer.",
		icon: TriangleAlert,
		badgeVariant: "warning",
	},
	budget: {
		label: "Stopped at the budget",
		description: "The remaining budget did not cover this test.",
		icon: OctagonPause,
		badgeVariant: "warning",
	},
} satisfies StatusDefs<string>;

function samePlace(left: TrialCitation, right: TrialCitation) {
	return (
		left.quote === right.quote &&
		left.source === right.source &&
		left.path === right.path &&
		left.startLine === right.startLine &&
		left.endLine === right.endLine
	);
}

function VersionResult({
	test,
	other,
	shared,
}: {
	test: VersionTest;
	other?: VersionTest;
	shared: TrialCitation[];
}) {
	const { title, name, outcome } = test;
	return (
		<Section level={3} size="sm" role="group" title={title} className="min-w-0">
			<div className="flex flex-wrap items-center gap-2">
				<StatusBadge
					def={
						outcome
							? definitionFor(OUTCOME_DEFS, outcome.outcome)
							: definitionFor(testStatus, test.state)
					}
					wrap
				/>
				{test.elapsedSeconds !== undefined && <span>{durationText(test.elapsedSeconds)}</span>}
				{test.cost !== undefined && <span>{formatCostUsd(test.cost)}</span>}
				{test.model && <span className="text-muted-foreground">{test.model}</span>}
			</div>
			{other && name !== other.name && <p>{name}</p>}
			{test.onCancel && (
				<Button variant="outline" size="sm" pending={test.cancelling} onClick={test.onCancel}>
					Cancel test <span className="sr-only">of {title}</span>
				</Button>
			)}
			{test.reason !== undefined && <p>{test.reason}</p>}
			{outcome && (
				<>
					<p className="font-medium">{outcome.summary}</p>
					<NotReadNote notRead={outcome.notRead ?? null} />
					<p>{outcome.explanation}</p>
					<Citations
						citations={outcome.citations.filter(
							(citation) => !shared.some((place) => samePlace(place, citation)),
						)}
					/>
					{outcome.problems.map((problem) => (
						<div key={problem.summary}>
							<p className="font-medium">{problem.summary}</p>
							<p>{problem.explanation}</p>
							<p>{problem.nextStep}</p>
							<Citations citations={problem.citations} />
						</div>
					))}
				</>
			)}
			{test.questions.map((question) => (
				<div key={question.key} className="space-y-1">
					<p className="font-medium">{question.question ?? question.key}</p>
					{other?.questions.some(
						(prior) =>
							prior.key === question.key &&
							prior.answer &&
							question.answer &&
							prior.answer !== question.answer,
					) && <p className="text-xs font-medium text-warning">Different answers</p>}
					{question.answer ? (
						<StatusBadge def={definitionFor(answerStatus, question.answer)} />
					) : (
						<p>No answer was accepted.</p>
					)}
					<p>{question.summary}</p>
					<p>{question.nextStep}</p>
					{question.citations.map((citation) => (
						<p key={codeCitationLocator(citation)}>{codeCitationLocator(citation)}</p>
					))}
				</div>
			))}
			<RepeatResults outcomes={test.repeatedOutcomes} />
			{test.steps}
		</Section>
	);
}

function Citations({ citations }: { citations: TrialCitation[] }) {
	return citations.map((citation) => (
		<blockquote key={codeCitationLocator(citation)} className="space-y-1 border-s-2 ps-3">
			<p className="text-xs text-muted-foreground">
				{citation.source} · {codeCitationLocator(citation)}
			</p>
			<p className="whitespace-pre-wrap">{citation.quote}</p>
		</blockquote>
	));
}

const answerStatus = {
	YES: {
		label: "Yes",
		description: "The answer was yes.",
		icon: CircleCheck,
		badgeVariant: "outline",
	},
	NO: { label: "No", description: "The answer was no.", icon: CircleX, badgeVariant: "outline" },
	OPEN: {
		label: "Open",
		description: "The evidence did not settle the question.",
		icon: CircleHelp,
		badgeVariant: "secondary",
	},
	INAPPLICABLE: {
		label: "Does not apply",
		description: "This question does not apply to the work.",
		icon: CircleDashed,
		badgeVariant: "secondary",
	},
} satisfies StatusDefs<PracticeQuestionAnswer>;

const outcomes = [
	"MET",
	"NOT_MET",
	"DOES_NOT_APPLY",
	"COULD_NOT_DETERMINE",
] satisfies ResultOutcome[];
const labels = {
	worse: "Worse",
	better: "Better",
	changed: "Changed",
	unanswered: "No comparison",
	same: "Same",
	unknown: "Without an expected answer",
};
type Group = keyof typeof labels;
const order: Group[] = ["worse", "better", "changed", "unanswered", "same", "unknown"];

function groupOf({ tests, expected, verdict }: Comparison): Group {
	const before = tests[0]?.outcome?.outcome;
	const after = tests[1]?.outcome?.outcome;
	if (!before || !after) return "unanswered";
	if (expected && verdict) return verdict;
	return before === after ? "same" : "changed";
}

function RepeatResults({ outcomes: runs }: { outcomes?: ResultOutcome[] }) {
	if (!runs || new Set(runs).size < 2) return null;
	return (
		<ul className="text-sm">
			{outcomes.map((item) => {
				const count = runs.filter((run) => run === item).length;
				return (
					count > 0 && (
						<li key={item}>
							{definitionFor(OUTCOME_DEFS, item).label} in {count} of {runs.length} runs
						</li>
					)
				);
			})}
		</ul>
	);
}

function CaseResults({ report }: { report: Comparison }) {
	const { saved, tests, expected, onExpect, workTitle } = report;
	const [before, after] = tests;
	const shared =
		before?.outcome?.citations.filter((citation) =>
			after?.outcome?.citations.some((other) => samePlace(citation, other)),
		) ?? [];
	return (
		<div className="min-w-0 space-y-5 py-3">
			<SavedWork title={workTitle} saved={saved} limitations={saved.limitations} />
			<Citations citations={shared} />
			{onExpect ? (
				<div className="space-y-2">
					<p className="font-medium">Expected</p>
					<ToggleGroup
						aria-label="Expected"
						variant="outline"
						className="flex-wrap"
						value={expected ? [expected] : []}
						onValueChange={(values) => onExpect(outcomes.find((item) => values.includes(item)))}
					>
						{outcomes.map((item) => (
							<ToggleGroupItem key={item} value={item}>
								{definitionFor(OUTCOME_DEFS, item).label}
							</ToggleGroupItem>
						))}
					</ToggleGroup>
				</div>
			) : (
				expected && (
					<p>
						Expected <StatusBadge def={definitionFor(OUTCOME_DEFS, expected)} />
					</p>
				)
			)}
			{!workTitle &&
				before?.outcome &&
				after?.outcome &&
				before.outcome.outcome !== after.outcome.outcome && (
					<p className="font-medium">
						The outcome changed from {definitionFor(OUTCOME_DEFS, before.outcome.outcome).label} to{" "}
						{definitionFor(OUTCOME_DEFS, after.outcome.outcome).label}.
					</p>
				)}
			<SideBySide>
				{tests.map((test) => (
					<VersionResult
						key={test.reviewId}
						test={test}
						other={test === before ? after : before}
						shared={shared}
					/>
				))}
			</SideBySide>
		</div>
	);
}

type Selection = Group | { before: ResultOutcome; after: ResultOutcome };
function matches(report: Comparison, selection: Selection) {
	if (typeof selection !== "string") {
		return (
			report.tests[0]?.outcome?.outcome === selection.before &&
			report.tests[1]?.outcome?.outcome === selection.after
		);
	}
	if (selection === "unknown") return !report.expected && groupOf(report) !== "unanswered";
	return groupOf(report) === selection && (selection !== "same" || report.expected !== undefined);
}

function ComparisonTotals({ reports }: { reports: Comparison[] }) {
	return (
		<Table aria-label="Test cost and time">
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Version</TableHead>
					<TableHead scope="col" numeric>
						Cost
					</TableHead>
					<TableHead scope="col" numeric>
						Sum of test times
					</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				{reports[0]?.tests.map(({ title }, index) => {
					const tests = reports.map((row) => row.tests[index]);
					const cost = tests.every((test) => test?.cost !== undefined)
						? tests.reduce((sum, test) => sum + (test?.cost ?? 0), 0)
						: undefined;
					const time = tests.every((test) => test?.elapsedSeconds !== undefined)
						? tests.reduce((sum, test) => sum + (test?.elapsedSeconds ?? 0), 0)
						: undefined;
					return (
						<TableRow key={title}>
							<TableHead scope="row">{title}</TableHead>
							<TableCell numeric>{cost === undefined ? "—" : formatCostUsd(cost)}</TableCell>
							<TableCell numeric>{time === undefined ? "—" : durationText(time)}</TableCell>
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}

export function PracticeTestMatrix({ reports }: { reports: Comparison[] }) {
	const [selection, select] = useState<Selection>();
	if (!reports.length) return <p>No test results yet.</p>;
	if (reports.length === 1) return <CaseResults report={reports[0]} />;
	const [before, after] = reports[0].tests;
	const paired = reports.filter((report) => groupOf(report) !== "unanswered");
	const rows = outcomes.filter((name) =>
		paired.some(({ tests }) => tests[0]?.outcome?.outcome === name),
	);
	const columns = outcomes.filter((name) =>
		paired.some(({ tests }) => tests[1]?.outcome?.outcome === name),
	);
	const ordered = reports.toSorted((a, b) => order.indexOf(groupOf(a)) - order.indexOf(groupOf(b)));
	const graded = reports.some((row) => row.onExpect || row.expected);
	const groups: Group[] = graded
		? ["better", "worse", "same", "unknown", "unanswered"]
		: ["changed", "same", "unanswered"];
	const inGroup = (report: Comparison, group: Selection) =>
		!graded && group === "same" ? groupOf(report) === "same" : matches(report, group);
	const cases = ordered.filter((row) =>
		selection ? inGroup(row, selection) : groupOf(row) !== "same",
	);
	return (
		<div className="@container space-y-5 text-sm wrap-anywhere" data-agent-hidden="">
			<Section title={after?.title ?? before?.title} description={before?.name}>
				<div className="flex flex-wrap gap-2">
					{groups.map((group) => {
						const count = reports.filter((row) => inGroup(row, group)).length;
						return (
							count > 0 && (
								<Toggle
									key={group}
									pressed={selection === group}
									onPressedChange={(pressed) => select(pressed ? group : undefined)}
									variant="outline"
								>
									<span className="font-semibold tabular-nums">{count}</span> {labels[group]}
								</Toggle>
							)
						);
					})}
				</div>
				<div className="grid items-start gap-6 @3xl:grid-cols-2">
					{paired.length > 0 && (
						<Table aria-label="Changes in outcome">
							<TableHeader>
								<TableRow>
									<TableHead scope="col">
										{before.title} → {after.title}
									</TableHead>
									{columns.map((item) => (
										<TableHead scope="col" numeric key={item}>
											{definitionFor(OUTCOME_DEFS, item).label}
										</TableHead>
									))}
								</TableRow>
							</TableHeader>
							<TableBody>
								{rows.map((from) => (
									<TableRow key={from}>
										<TableHead scope="row">{definitionFor(OUTCOME_DEFS, from).label}</TableHead>
										{columns.map((to) => {
											const pair = { before: from, after: to };
											const count = paired.filter((row) => matches(row, pair)).length;
											return (
												<TableCell numeric key={to}>
													{count === 0 ? (
														"—"
													) : (
														<Toggle
															variant={from === to ? "default" : "outline"}
															pressed={
																typeof selection === "object" &&
																selection.before === from &&
																selection.after === to
															}
															onPressedChange={(pressed) => select(pressed ? pair : undefined)}
															aria-label={`${count} from ${definitionFor(OUTCOME_DEFS, from).label} to ${definitionFor(OUTCOME_DEFS, to).label}`}
														>
															{count}
														</Toggle>
													)}
												</TableCell>
											);
										})}
									</TableRow>
								))}
							</TableBody>
						</Table>
					)}
					<ComparisonTotals reports={reports} />
				</div>
			</Section>
			<Section
				title="Saved cases"
				actions={
					selection ? (
						<Button variant="ghost" size="sm" onClick={() => select(undefined)}>
							Clear filter
						</Button>
					) : undefined
				}
			>
				{cases.length === 0 && (
					<p>{selection ? "No cases match this filter." : "All pairs have the same outcome."}</p>
				)}
				<div className="divide-y">
					{cases.map((row) => {
						const group = groupOf(row);
						return (
							<Collapsible key={row.saved.caseRef}>
								<CollapsibleSummary className="w-full py-3 text-start hover:no-underline">
									<span className="grid min-w-0 flex-1 items-center gap-2 @2xl:grid-cols-[1fr_8rem_19rem]">
										<span className="font-medium group-hover/summary:underline">
											{row.workTitle ?? `Work ${row.saved.itemId}`}
										</span>
										<span className="text-sm text-muted-foreground">{labels[group]}</span>
										<span className="flex flex-wrap items-center gap-2">
											{row.tests.map((test, index) => (
												<span key={test.reviewId} className="inline-flex items-center gap-2">
													{index > 0 && <span aria-hidden>→</span>}
													<span className="sr-only">{test.title}</span>
													<StatusBadge
														wrap
														def={
															test.outcome
																? definitionFor(OUTCOME_DEFS, test.outcome.outcome)
																: definitionFor(testStatus, test.state)
														}
													/>
												</span>
											))}
										</span>
									</span>
								</CollapsibleSummary>
								<CollapsibleContent>
									<CaseResults report={row} />
								</CollapsibleContent>
							</Collapsible>
						);
					})}
				</div>
			</Section>
		</div>
	);
}
