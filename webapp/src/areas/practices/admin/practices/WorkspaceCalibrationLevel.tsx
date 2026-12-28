import {
	CircleCheck,
	CircleHelp,
	CircleDashed,
	CircleX,
	Ban,
	CheckCircle,
	Clock,
	Hourglass,
	OctagonPause,
	TriangleAlert,
} from "lucide-react";
import { type ReactNode, useState } from "react";
import type { PracticeQuestionAnswer, SavedCase, TrialCitation } from "@/api/types.gen";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { codeCitationLocator } from "@/components/practice-vocabulary/evidence-source-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Alert, AlertRegion, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { durationText, formatDateTime } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { caseLimitation, type Comparison, type TestPlan, type VersionTest } from "./calibration";
import { useCalibrationClock } from "./use-calibration-clock";

import { TrialResult } from "./TrialResult";
import { WorkspaceSavedCases, type WorkspaceSavedCasesProps } from "./WorkspaceSavedCases";

type View =
	| { kind: "cases"; selection: WorkspaceSavedCasesProps }
	| {
			kind: "plan";
			plan: TestPlan;
			starting?: boolean;
			selection: WorkspaceSavedCasesProps;
			onStart: () => void;
			onEdit: () => void;
	  }
	| { kind: "report"; report: Comparison }
	| { kind: "unavailable"; onChoose: () => void };

export interface WorkspaceCalibrationLevelProps {
	path?: LevelPath;
	nested?: boolean;
	action: "Test workflow" | "Compare versions";
	state: PanelState<{
		view: View;
		refusal?: string;
	}>;
}

export function WorkspaceCalibrationLevel({
	path,
	nested,
	action,
	state,
}: WorkspaceCalibrationLevelProps) {
	const view = state.status === "ready" ? state.view : undefined;
	const saved = savedWorkOf(view);
	const now = useCalibrationClock([saved?.expiresAt]);
	const expired = saved !== undefined && saved.expiresAt.getTime() <= now;
	const refusal = state.status === "ready" ? state.refusal : undefined;
	const selection = selectionFor(view);
	return (
		<>
			{path && (
				<LevelHeader
					current="Calibration"
					title={action}
					path={path}
					nested={nested}
					description="Tests send no feedback. They do not publish a version, put it in use or change live reviews."
				/>
			)}
			{path === undefined && <h2 className="text-lg font-semibold">{action}</h2>}
			<DrawerBody>
				<div className="space-y-5 text-sm wrap-anywhere" data-agent-hidden="">
					<AlertRegion>
						{state.status === "loading" && <span className="sr-only">Loading the test…</span>}
						{expired && <p>This saved work is unavailable. Choose work you can still read.</p>}
					</AlertRegion>
					{state.status === "loading" && (
						<div className="space-y-3" aria-hidden>
							<Skeleton className="h-6 w-40" />
							<Skeleton className="h-20 w-full" />
							<Skeleton className="h-6 w-48" />
							<Skeleton className="h-20 w-full" />
						</div>
					)}
					{state.status === "error" && (
						<QueryErrorAlert title="We could not load the test" {...state} />
					)}

					{view?.kind === "unavailable" && (
						<p>This saved work is unavailable. Choose work you can still read.</p>
					)}
					{view?.kind === "unavailable" && (
						<Button variant="outline" onClick={view.onChoose}>
							Choose work
						</Button>
					)}
					{!expired && view?.kind !== "unavailable" && (
						<>
							{refusal !== undefined && (
								<Alert variant="destructive">
									<AlertTitle>We could not complete this request</AlertTitle>
									<AlertDescription>{refusal}</AlertDescription>
								</Alert>
							)}
							{selection && (
								<div hidden={view?.kind === "plan"}>
									<WorkspaceSavedCases {...selection} />
								</div>
							)}
							{view?.kind === "plan" && <Plan plan={view.plan} />}
							{view?.kind === "report" && <Report report={view.report} />}
						</>
					)}
				</div>
			</DrawerBody>
			{view?.kind === "plan" && (
				<DrawerFooter>
					<Button variant="outline" disabled={view.starting} onClick={view.onEdit}>
						{expired ? "Choose work" : "Change plan"}
					</Button>
					{!expired && (
						<Button pending={view.starting} onClick={view.onStart}>
							{view.starting === true ? "Starting…" : startLabel(view.plan)}
						</Button>
					)}
				</DrawerFooter>
			)}
		</>
	);
}

function selectionFor(view?: View) {
	return view?.kind === "cases" || view?.kind === "plan" ? view.selection : undefined;
}

function savedWorkOf(view?: View) {
	if (view?.kind === "plan") {
		return view.plan.saved;
	}
	return view?.kind === "report" ? view.report.saved : undefined;
}

function startLabel({ versions }: TestPlan) {
	return versions.length === 1 ? "Start test" : "Start tests";
}

function SavedWork({ saved, limitations }: { saved: SavedCase; limitations: string[] }) {
	return (
		<Section
			level={3}
			size="sm"
			title={`Work ${saved.itemId} · ${saved.itemVersion}`}
			description={`Captured ${formatDateTime(saved.capturedAt)} · Expires by ${formatDateTime(saved.expiresAt)}`}
		>
			{saved.note !== undefined && <p className="whitespace-pre-wrap">Your note: {saved.note}</p>}
			{saved.noteEditedAt && <p>Note last edited {formatDateTime(saved.noteEditedAt)}</p>}
			{limitations.map((code) => (
				<p key={code}>{caseLimitation(code)}</p>
			))}
		</Section>
	);
}

function SideBySide({ children }: { children: ReactNode }) {
	return (
		<div className="@container">
			<div className="grid gap-5 @lg:grid-cols-[repeat(auto-fit,minmax(14rem,1fr))]">
				{children}
			</div>
		</div>
	);
}

function Plan({ plan }: { plan: TestPlan }) {
	return (
		<>
			<SavedWork saved={plan.saved} limitations={plan.limitations} />
			<SideBySide>
				{plan.versions.map(({ title, name, scope, model }) => (
					<Section key={title} level={3} size="sm" title={title} description={name}>
						<DescriptionList variant="compact">
							<DescriptionListRow label="Scope">{scope}</DescriptionListRow>
							<DescriptionListRow label="Model">{model}</DescriptionListRow>
						</DescriptionList>
					</Section>
				))}
			</SideBySide>
			<p>
				{plan.estimatedCost === undefined
					? "No cost estimate is available."
					: `Estimated total: about ${formatCostUsd(plan.estimatedCost)}.`}
			</p>
			<p>Actual costs can vary. A test stops when the budget runs out.</p>
		</>
	);
}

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

function Report({ report }: { report: Comparison }) {
	const { saved, tests } = report;
	const [selected, setSelected] = useState<string>();
	const focused = tests.find(({ reviewId }) => reviewId === selected);
	const detailed =
		focused === undefined ? tests : [focused, ...tests.filter((test) => test !== focused)];
	return (
		<>
			<p>These results describe this saved work only.</p>
			<SavedWork saved={saved} limitations={saved.limitations} />
			<PracticeTestMatrix reports={[report]} selected={selected} onRead={setSelected} />
			<SideBySide>
				{detailed.map((test) => (
					<VersionResult key={test.reviewId} test={test} />
				))}
			</SideBySide>
		</>
	);
}

function changedOutcome(tests: VersionTest[]) {
	return (
		tests.every(({ outcome }) => outcome !== undefined) &&
		new Set(tests.map(({ outcome }) => outcome?.outcome)).size > 1
	);
}

export function PracticeTestMatrix({
	reports,
	selected,
	onRead,
}: {
	reports: Comparison[];
	selected?: string;
	onRead: (reviewId: string | undefined) => void;
}) {
	const titles = [...new Set(reports.flatMap(({ tests }) => tests.map(({ title }) => title)))];
	const ordered = [...reports].sort(
		(a, b) => Number(changedOutcome(b.tests)) - Number(changedOutcome(a.tests)),
	);
	return (
		<Table>
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Saved work</TableHead>
					{titles.map((title) => (
						<TableHead key={title} scope="col">
							{title}
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>
				{ordered.map(({ saved, tests }) => (
					<TableRow key={saved.caseRef}>
						<TableCell>
							<p>Work {saved.itemId}</p>
							{changedOutcome(tests) && (
								<p className="text-xs text-muted-foreground">Outcome changed</p>
							)}
						</TableCell>
						{titles.map((title) => {
							const test = tests.find((row) => row.title === title);
							return (
								<TableCell key={title}>
									{test === undefined ? (
										<span className="text-xs text-muted-foreground">No test</span>
									) : (
										<TestMatrixCell
											test={test}
											work={saved.itemId}
											selected={selected}
											onRead={onRead}
										/>
									)}
								</TableCell>
							);
						})}
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}

function TestMatrixCell({
	test,
	work,
	selected,
	onRead,
}: {
	test: VersionTest;
	work: string;
	selected: string | undefined;
	onRead: (id: string | undefined) => void;
}) {
	const { cost, elapsedSeconds, outcome, reviewId, state, title } = test;
	return (
		<div className="flex flex-col items-start gap-1">
			<StatusBadge
				def={
					outcome ? definitionFor(OUTCOME_DEFS, outcome.outcome) : definitionFor(testStatus, state)
				}
			/>
			{elapsedSeconds !== undefined && (
				<span className="text-xs">{durationText(elapsedSeconds)}</span>
			)}
			{cost !== undefined && <span className="text-xs">{formatCostUsd(cost)}</span>}
			<Toggle
				variant="outline"
				size="sm"
				pressed={selected === reviewId}
				onPressedChange={(pressed) => onRead(pressed ? reviewId : undefined)}
				aria-label={`Read result for ${title} on work ${work}`}
			>
				Read result
			</Toggle>
		</div>
	);
}

function VersionResult({ test }: { test: VersionTest }) {
	const { title, name, outcome } = test;
	const facts = [
		{ label: "Model", value: test.model },
		{
			label: "Time",
			value: test.elapsedSeconds === undefined ? undefined : durationText(test.elapsedSeconds),
		},
		{ label: "Cost", value: test.cost === undefined ? undefined : formatCostUsd(test.cost) },
	].filter(({ value }) => value !== undefined);
	return (
		<Section level={3} size="sm" title={title} description={name} className="min-w-0">
			<StatusBadge def={definitionFor(testStatus, test.state)} wrap />
			{facts.length > 0 && (
				<DescriptionList variant="compact">
					{facts.map(({ label, value }) => (
						<DescriptionListRow key={label} label={label}>
							{value}
						</DescriptionListRow>
					))}
				</DescriptionList>
			)}
			{test.onCancel && (
				<Button variant="outline" size="sm" pending={test.cancelling} onClick={test.onCancel}>
					Cancel test <span className="sr-only">of {title}</span>
				</Button>
			)}
			{test.reason !== undefined && <p>{test.reason}</p>}
			{outcome && (
				<>
					<TrialResult
						title={name}
						result={{ status: "ready", trial: { outcome, outcomeRemoved: false } }}
					/>
					<p>{outcome.explanation}</p>
					<Citations citations={outcome.citations} />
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
					<p>{question.question ?? question.key}</p>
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
			{test.steps}
		</Section>
	);
}

function Citations({ citations }: { citations: TrialCitation[] }) {
	return citations.map((citation) => (
		<blockquote key={codeCitationLocator(citation)} className="space-y-1">
			<p className="font-medium">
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
