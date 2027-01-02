import { FlaskConicalIcon } from "lucide-react";

import type { ReactNode } from "react";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
	TableSkeleton,
} from "@/components/ui/table";
import { OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";

import { TEST_READING_DEFS } from "./test-reading-defs";
import { TestOutcome } from "./TestOutcome";
import { TEST_LEVEL_KIND, type WorkflowTestRow } from "./workflow-tests";

export interface WorkflowTestsProps {
	state: "loading" | "ready";
	rows: readonly WorkflowTestRow[];
	/** The tested version, as "Version 4". */
	version: string;
	/** False when the tested version is the one in use: there is then nothing to compare with. */
	comparing: boolean;
	/** Tests are running. The rows show what has finished. */
	running: boolean;
	estimating?: boolean;
	/** Tests that did not start, each with the reason to show. */
	refused?: readonly { id: string; testCase: string; practice: string; reason: string }[];
	error?: string;
	/** The control that adds a test case. */
	addTestCase?: ReactNode;
	/** Absent when this admin cannot run tests now. */
	onRun?: () => void;
}

const NOTE = "A test uses the workspace’s AI budget and sends no feedback.";

const NO_REFUSALS: NonNullable<WorkflowTestsProps["refused"]> = [];

/** Every test case of a workflow version, with what each practice found against the expected answer. */
export function WorkflowTests({
	state,
	rows,
	version,
	comparing,
	running,
	estimating = false,
	refused = NO_REFUSALS,
	error,
	addTestCase,
	onRun,
}: WorkflowTestsProps) {
	if (state === "ready" && rows.length === 0) {
		return (
			<EmptyState
				icon={<FlaskConicalIcon aria-hidden />}
				title="No test cases yet"
				headingLevel={2}
				description="A test case is saved work with the answer you expect for a practice, and the reason. Add one to see what a change to this workflow gets right and wrong."
				action={addTestCase}
			/>
		);
	}
	const counts = statusValues(TEST_READING_DEFS).flatMap((reading) => {
		const count = rows.filter((row) => row.reading === reading).length;
		return count > 0 ? [{ reading, count }] : [];
	});
	const runLabel = running ? "Running tests…" : "Run tests";
	const columns = [
		"Test case",
		"Practice",
		"Expected answer",
		...(comparing ? ["Version in use"] : []),
		comparing ? version : "Actual outcome",
		"Result",
	];
	return (
		<div className="space-y-4 text-sm">
			<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
				<ul className="me-auto flex flex-wrap items-center gap-2" aria-label="Results">
					{counts.map(({ reading, count }) => (
						<li key={reading} className="inline-flex items-center gap-1.5">
							<span className="font-medium tabular-nums">{count}</span>
							<StatusBadge def={definitionFor(TEST_READING_DEFS, reading)} />
						</li>
					))}
				</ul>
				{addTestCase}
				{onRun && (
					<Button pending={running || estimating} onClick={onRun}>
						{estimating ? "Estimating cost…" : runLabel}
					</Button>
				)}
			</div>
			<p className="text-muted-foreground">{NOTE}</p>
			{error !== undefined && (
				<Alert variant="destructive">
					<AlertTitle>Tests did not start</AlertTitle>
					<AlertDescription>{error}</AlertDescription>
				</Alert>
			)}
			{refused.length > 0 && (
				<Alert variant="warning">
					<AlertTitle>
						{refused.length === 1
							? "1 test did not start"
							: `${refused.length} tests did not start`}
					</AlertTitle>
					<AlertDescription>
						<ul>
							{refused.map((refusal) => (
								<li key={refusal.id}>
									{refusal.testCase} · {refusal.practice}: {refusal.reason}
								</li>
							))}
						</ul>
					</AlertDescription>
				</Alert>
			)}
			<Table aria-label="Test cases" aria-busy={state === "loading"} bordered stacked>
				<TableHeader>
					<TableRow>
						{columns.map((column) => (
							<TableHead scope="col" key={column}>
								{column}
							</TableHead>
						))}
					</TableRow>
				</TableHeader>
				{state === "loading" ? (
					<TableSkeleton columns={columns.map(() => "w-24")} rows={4} />
				) : (
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.id}>
								<TableHead scope="row" variant="body">
									<DetailStackLink
										entry={{ kind: TEST_LEVEL_KIND, id: row.level }}
										className="font-medium underline-offset-4 hover:underline"
									>
										{row.testCase}
									</DetailStackLink>
								</TableHead>
								<TableCell label="Practice">
									{row.practice}
									{row.about !== undefined && (
										<div className="text-xs text-muted-foreground">{row.about}</div>
									)}
								</TableCell>
								<TableCell label="Expected answer">
									{row.expected === undefined ? (
										<span className="text-muted-foreground">Not decided</span>
									) : (
										<StatusBadge def={definitionFor(OUTCOME_DEFS, row.expected)} />
									)}
								</TableCell>
								{comparing && (
									<TableCell label="Version in use">
										<TestOutcome side={row.inUse} />
									</TableCell>
								)}
								<TableCell label={comparing ? version : "Actual outcome"}>
									<TestOutcome side={row.tested} />
								</TableCell>
								<TableCell label="Result">
									<StatusBadge def={definitionFor(TEST_READING_DEFS, row.reading)} />
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				)}
			</Table>
		</div>
	);
}
