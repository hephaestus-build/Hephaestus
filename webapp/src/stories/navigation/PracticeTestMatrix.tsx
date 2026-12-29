import {
	ArrowDown,
	ArrowRight,
	Ban,
	CheckCircle,
	Clock,
	Hourglass,
	OctagonPause,
	TriangleAlert,
} from "lucide-react";
import { type ReactNode, useId, useRef, useState } from "react";
import type { ResultOutcome, TrialCitation } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { codeCitationLocator } from "@/components/practice-vocabulary/evidence-source-defs";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { Meter } from "@/components/ui/meter";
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
import { useFocusedShortcut } from "@/lib/keyboard-shortcuts";
import { formatCostUsd } from "@/lib/money";
import type { Comparison, VersionTest } from "./calibration";
import { SavedWork, SideBySide } from "./CalibrationWork";

const testStatus = {
	untested: {
		label: "Not tested",
		description: "This version has no test on the saved copy.",
		icon: Hourglass,
		badgeVariant: "secondary",
	},
	failed: {
		label: "Failed",
		description: "The test failed.",
		icon: TriangleAlert,
		badgeVariant: "destructive",
	},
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
		description: "The test couldn’t run.",
		icon: Ban,
		badgeVariant: "warning",
	},
	incomplete: {
		label: "Incomplete",
		description: "The test returned no result.",
		icon: TriangleAlert,
		badgeVariant: "warning",
	},
	budget: {
		label: "Stopped at the budget",
		description: "The remaining budget didn’t cover this test.",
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

export function VersionResult({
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
				{test.model !== undefined && <span className="text-muted-foreground">{test.model}</span>}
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

const outcomes = [
	"MET",
	"NOT_MET",
	"DOES_NOT_APPLY",
	"COULD_NOT_DETERMINE",
] satisfies ResultOutcome[];
function RepeatResults({ outcomes: runs }: { outcomes?: ResultOutcome[] }) {
	if (!runs || new Set(runs).size < 2) {
		return null;
	}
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
	const { saved, tests, expected, onExpect } = report;
	const [before, after] = tests;
	const shared =
		before?.outcome?.citations.filter(
			(citation) =>
				tests.length > 1 &&
				tests
					.slice(1)
					.every(
						(test) => test.outcome?.citations.some((other) => samePlace(citation, other)) === true,
					),
		) ?? [];
	return (
		<div className="min-w-0 space-y-5 py-3">
			<SavedWork inline={tests.length > 1} saved={saved} limitations={saved.limitations} />
			<Citations citations={shared} />
			{onExpect ? (
				<div className="space-y-2">
					<p className="font-medium">Expected</p>
					<ToggleGroup
						aria-label="Expected"
						variant="outline"
						spacing={1}
						className="@max-lg:grid @max-lg:w-full @max-lg:grid-cols-2"
						value={expected ? [expected] : []}
						onValueChange={(values) => onExpect(outcomes.find((item) => values.includes(item)))}
					>
						{outcomes.map((item) => (
							<ToggleGroupItem
								key={item}
								value={item}
								className="@max-lg:h-auto @max-lg:whitespace-normal"
							>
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
			<SideBySide>
				{tests.map((test) => (
					<VersionResult
						key={test.reviewId ?? test.title}
						test={test}
						other={test === before ? after : before}
						shared={shared}
					/>
				))}
			</SideBySide>
		</div>
	);
}

const verdicts = [
	"Now wrong",
	"Now right",
	"Still wrong",
	"Still right",
	"No expected answer",
	"No comparison",
] as const;
type Verdict = (typeof verdicts)[number];
interface Pair {
	before: ResultOutcome;
	after: ResultOutcome;
}
type Selection = Verdict | Pair;

function assess(report: Comparison, candidate: number) {
	const before = report.tests[0]?.outcome?.outcome;
	const after = report.tests[candidate]?.outcome?.outcome;
	const pair = before && after ? { before, after } : undefined;
	const changed = pair !== undefined && before !== after;
	const { expected } = report;
	let verdict: Verdict = "No comparison";
	if (!expected) {
		verdict = "No expected answer";
	} else if (pair && expected === after) {
		verdict = changed ? "Now right" : "Still right";
	} else if (pair) {
		verdict = expected === before ? "Now wrong" : "Still wrong";
	}
	let order = 3;
	if (changed) {
		order = verdicts.indexOf(verdict);
		if (order > 2) {
			order = 2;
		}
	}
	return { report, pair, changed, verdict, order };
}
type CaseRow = ReturnType<typeof assess>;

function includesRow(row: CaseRow, selection?: Selection) {
	if (selection === undefined) {
		return true;
	}
	if (typeof selection === "string") {
		return row.verdict === selection;
	}
	return row.pair?.before === selection.before && row.pair.after === selection.after;
}

const outcomeLabel = (item: ResultOutcome) => definitionFor(OUTCOME_DEFS, item).label;
function Movement({
	rows,
	selection,
	select,
	from,
	to,
}: {
	rows: CaseRow[];
	selection?: Selection;
	select: (value?: Selection) => void;
	from: string;
	to: string;
}) {
	const before = outcomes.filter((item) => rows.some((row) => row.pair?.before === item));
	const after = outcomes.filter((item) => rows.some((row) => row.pair?.after === item));

	return (
		<Collapsible>
			<CollapsibleSummary>Counts by original and new outcome</CollapsibleSummary>
			<CollapsibleContent>
				<Table aria-label="Counts by original and new outcome">
					<TableHeader>
						<TableRow>
							<TableHead scope="col">
								{from} → {to}
							</TableHead>
							{after.map((item) => (
								<TableHead scope="col" numeric key={item}>
									{outcomeLabel(item)}
								</TableHead>
							))}
						</TableRow>
					</TableHeader>
					<TableBody>
						{before.map((a) => (
							<TableRow key={a}>
								<TableHead scope="row">{outcomeLabel(a)}</TableHead>
								{after.map((b) => {
									const pair = { before: a, after: b };
									const count = rows.filter((row) => includesRow(row, pair)).length;
									return (
										<TableCell numeric key={b}>
											{count === 0 ? (
												"—"
											) : (
												<Toggle
													variant={a === b ? "default" : "outline"}
													pressed={
														typeof selection === "object" &&
														selection.before === a &&
														selection.after === b
													}
													onPressedChange={(pressed) => select(pressed ? pair : undefined)}
													aria-label={`${count} from ${outcomeLabel(a)} to ${outcomeLabel(b)}`}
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
			</CollapsibleContent>
		</Collapsible>
	);
}

function ResultChip({ test }: { test: VersionTest }) {
	return (
		<StatusBadge
			wrap
			def={
				test.outcome
					? definitionFor(OUTCOME_DEFS, test.outcome.outcome)
					: definitionFor(testStatus, test.state)
			}
		/>
	);
}

interface VersionFigures {
	cost?: number;
	seconds?: number;
	costDifferencePerReview?: number;
}

function Figures({
	figures,
	count,
	titles,
}: {
	figures: VersionFigures[];
	count: number;
	titles: string[];
}) {
	const [a, b] = figures;
	if (
		!a ||
		!b ||
		(a.cost === undefined &&
			b.cost === undefined &&
			a.seconds === undefined &&
			b.seconds === undefined)
	) {
		return null;
	}
	const largest = Math.max(a.cost ?? 0, b.cost ?? 0);
	return (
		<div className="flex flex-wrap gap-x-6 gap-y-3 tabular-nums">
			{a.cost !== undefined && b.cost !== undefined && (
				<div>
					<p className="hidden text-xs text-muted-foreground @2xl:block">Cost per review</p>
					<p className="text-lg font-semibold">
						{formatCostUsd(a.cost / count)} → {formatCostUsd(b.cost / count)}
						<span className="@2xl:hidden"> per review</span>
					</p>
					{b.costDifferencePerReview !== undefined && b.costDifferencePerReview !== 0 && (
						<p className="hidden text-xs text-muted-foreground @2xl:block">
							{formatCostUsd(Math.abs(b.costDifferencePerReview))}{" "}
							{b.costDifferencePerReview > 0 ? "more" : "less"} per review
						</p>
					)}
				</div>
			)}
			{figures.map(({ cost, seconds }, i) => (
				<div key={titles[i]} className="hidden space-y-1 @2xl:block">
					<p className="text-xs text-muted-foreground">{titles[i]}</p>
					<p className="font-medium">
						{formatCostUsd(cost)} total{" "}
						{seconds !== undefined && (
							<span className="text-muted-foreground"> · {durationText(seconds)} in tests</span>
						)}
					</p>
					{cost !== undefined && largest > 0 && (
						<Meter
							aria-label={`Total cost of ${titles[i] ?? "version"} in US dollars`}
							value={cost}
							max={largest}
						/>
					)}
				</div>
			))}
		</div>
	);
}

function headline(changed: number, total: number, compared: number) {
	if (compared === 0) {
		return "No results to compare yet";
	}
	if (total === 1) {
		return changed === 1 ? "The outcome changed" : "The outcome stayed the same";
	}
	return `${changed} of ${total} cases change`;
}

export function PracticeTestMatrix({
	reports,
	totals,
	actions,
}: {
	reports: Comparison[];
	totals?: VersionFigures[];
	actions?: ReactNode;
}) {
	const [selection, select] = useState<Selection>();
	const [onlyChanges, filterChanges] = useState(false);
	const [selectedVersion, chooseVersion] = useState<number>();
	const single = reports.length === 1;
	const [opened, open] = useState(single ? reports[0]?.saved.caseRef : undefined);
	const prefix = useId();
	const trigger = useRef<HTMLButtonElement>(null);
	useFocusedShortcut(trigger, opened === undefined ? null : "ArrowDown ArrowUp", (event) =>
		move(event.key === "ArrowDown" ? 1 : -1),
	);
	const first = reports[0];
	if (!first) {
		return <p>No test results yet</p>;
	}
	if (first.tests.length === 1) {
		return <CaseResults report={first} />;
	}
	const candidate = selectedVersion ?? first.tests.length - 1;
	const baseline = first.tests[0];
	const version = first.tests[candidate];
	const rows = reports.map((report) => assess(report, candidate)).sort((a, b) => a.order - b.order);
	const worse = rows.filter((row) => row.verdict === "Now wrong").length;
	const changed = rows.filter((row) => row.changed);
	const compared = rows.filter((row) => row.pair !== undefined);
	const untested = rows.filter(
		({ report }) =>
			report.tests[0]?.state === "untested" || report.tests[candidate]?.state === "untested",
	).length;
	const unfinished = rows.length - compared.length - untested;
	const graded = reports.some((row) => row.onExpect !== undefined || row.expected !== undefined);
	const visible = rows.filter(
		(row) => (!onlyChanges || row.changed) && includesRow(row, selection),
	);
	const changes = visible.filter((row) => row.changed);
	const breakdown = verdicts.flatMap((label) => {
		const count = changed.filter((row) => row.verdict === label).length;
		const words =
			label === "No expected answer" ? "without an expected answer" : label.toLowerCase();
		return count > 0 ? [`${count} ${words}`] : [];
	});
	function move(direction: number) {
		const index = changes.findIndex((row) => row.report.saved.caseRef === opened);
		const next = changes.at((index + direction + changes.length) % changes.length);
		if (next) {
			open(next.report.saved.caseRef);
			const id = `${prefix}-${visible.indexOf(next)}`;
			requestAnimationFrame(() => document.getElementById(id)?.scrollIntoView({ block: "start" }));
		}
	}
	return (
		<div className="@container space-y-4 text-sm wrap-anywhere" data-agent-hidden="">
			<div className="flex flex-wrap items-start justify-between gap-4">
				<div className="space-y-1">
					{!single && <p className="text-muted-foreground">{baseline?.name}</p>}
					<h2 className="text-xl font-semibold">
						{headline(changed.length, rows.length, compared.length)}
					</h2>
					{graded && breakdown.length > 0 && <p>{breakdown.join(", ")}</p>}
					{untested > 0 && <p>{untested} not tested yet</p>}
					{unfinished > 0 && <p>{unfinished} without a result to compare</p>}
				</div>
				{totals && totals[0] && totals[candidate] && baseline && version && (
					<Figures
						figures={[totals[0], totals[candidate]]}
						count={rows.length}
						titles={[baseline.title, version.title]}
					/>
				)}
			</div>
			<p className="text-xs text-muted-foreground @2xl:hidden">
				{baseline?.title} → {version?.title}
			</p>
			{first.tests.length > 2 && (
				<ToggleGroup
					aria-label="Compare with the version in use"
					variant="outline"
					value={[String(candidate)]}
					onValueChange={(values) => {
						if (values[0] !== undefined) {
							chooseVersion(Number(values[0]));
							select(undefined);
						}
					}}
				>
					{first.tests.slice(1).map((test, i) => (
						<ToggleGroupItem key={test.reviewId ?? test.title} value={String(i + 1)}>
							{test.title}
						</ToggleGroupItem>
					))}
				</ToggleGroup>
			)}
			{!single && (
				<div className="flex flex-wrap items-center gap-1">
					<Toggle variant="outline" pressed={onlyChanges} onPressedChange={filterChanges}>
						Only changes
					</Toggle>
					{graded &&
						verdicts.map((label) => {
							const count = rows.filter(
								(row) => (!onlyChanges || row.changed) && row.verdict === label,
							).length;
							return (
								(count > 0 || selection === label) && (
									<Toggle
										key={label}
										pressed={selection === label}
										onPressedChange={(pressed) => select(pressed ? label : undefined)}
									>
										{count} {label}
									</Toggle>
								)
							);
						})}
					{(selection !== undefined || onlyChanges) && (
						<Button
							size="sm"
							variant="ghost"
							onClick={() => {
								select(undefined);
								filterChanges(false);
							}}
						>
							Clear filter
						</Button>
					)}
					{changes.length > 0 && (
						<Button className="ms-auto" size="sm" variant="outline" onClick={() => move(1)}>
							Next change <ArrowDown aria-hidden />
						</Button>
					)}
				</div>
			)}
			{visible.length === 0 ? (
				<p>No cases match this filter</p>
			) : (
				<Table bordered aria-label="Saved cases">
					<TableHeader className="@max-2xl:sr-only">
						<TableRow>
							<TableHead scope="col">Saved case</TableHead>
							{first.tests.map((test) => (
								<TableHead key={test.reviewId ?? test.title} scope="col">
									{test.title}
								</TableHead>
							))}
							<TableHead scope="col">Against expected</TableHead>
						</TableRow>
					</TableHeader>
					{visible.map(({ report, changed: diff, verdict }, index) => {
						const id = report.saved.caseRef;
						const expanded = opened === id;
						const name =
							report.workTitle ?? `Work ${report.saved.itemId} · ${report.saved.itemVersion}`;

						return (
							<Collapsible
								key={id}
								open={expanded}
								onOpenChange={(show) => open(show ? id : undefined)}
								render={<tbody />}
							>
								<TableRow
									className="relative @max-2xl:flex @max-2xl:flex-wrap @max-2xl:items-center"
									divider={expanded ? "none" : "after"}
								>
									<TableHead scope="row" variant="body" className="@max-2xl:w-full @max-2xl:pb-0">
										<CollapsibleSummary
											id={`${prefix}-${index}`}
											ref={expanded ? trigger : undefined}
										>
											<span className="whitespace-normal after:absolute after:inset-0">{name}</span>
										</CollapsibleSummary>
									</TableHead>
									{report.tests.map((test, i) => (
										<TableCell
											key={test.reviewId ?? test.title}
											className={i === candidate || i === 0 ? "@max-2xl:pt-1" : "@max-2xl:hidden"}
										>
											<div className="flex items-center gap-2">
												{i === candidate && (
													<ArrowRight
														className={
															diff
																? "size-4 text-foreground"
																: "size-4 text-muted-foreground @2xl:invisible"
														}
														aria-label={diff ? "Changed" : undefined}
													/>
												)}
												<span className="sr-only">{test.title}</span>
												<ResultChip test={test} />
											</div>
										</TableCell>
									))}
									<TableCell className="@max-2xl:pt-1">
										<span className={diff ? "font-medium" : "text-muted-foreground"}>
											{verdict}
										</span>
									</TableCell>
								</TableRow>
								<CollapsibleContent render={<TableRow variant="static" />}>
									<TableCell colSpan={first.tests.length + 2} className="whitespace-normal">
										<div className="ps-5.5">
											<CaseResults report={report} />
										</div>
									</TableCell>
								</CollapsibleContent>
							</Collapsible>
						);
					})}
				</Table>
			)}
			{!single && compared.length > 0 && baseline && version && (
				<Movement
					rows={rows}
					selection={selection}
					select={(value) => {
						select(value);
						filterChanges(false);
					}}
					from={baseline.title}
					to={version.title}
				/>
			)}
			{actions !== undefined && (
				<div className="flex flex-wrap items-center gap-2">
					{actions}
					{worse > 0 && (
						<p>
							{worse === 1 ? "1 result gets worse" : `${worse} results get worse`} against the
							expected answers.
						</p>
					)}
				</div>
			)}
		</div>
	);
}
