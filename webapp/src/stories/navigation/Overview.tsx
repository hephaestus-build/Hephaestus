import { useState } from "react";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import {
	type ReviewRange,
	REVIEW_RANGES,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { useJourney, type Visit } from "./journey";
import { inUse, overviewPeriod, scopeOf, workOf } from "./overview/linked-overview-fixtures";
import { healthy } from "./overview/overview-fixtures";
import { type ActivityPart, selectionOfDays } from "./overview/overview-period";
import { ago, asOf, snapshot } from "./overview/review-flow-fixtures";
import { Period } from "./overview/ReviewListLink";
import { WorkspaceActivityPage } from "./overview/WorkspaceActivityPage";
import { WorkspaceActivitySummary } from "./overview/WorkspaceActivitySummary";
import { WorkspaceBudgetLines } from "./overview/WorkspaceBudgetLines";
import { WorkspaceBudgetSnapshot } from "./overview/WorkspaceBudgetSnapshot";
import { WorkspaceNowLine } from "./overview/WorkspaceNowLine";
import { WorkspaceOverviewPage } from "./overview/WorkspaceOverviewPage";

const report = usageReport();
const calls = overviewPeriod("normal", "all").usage.models.filter(
	(row) => row.day.toISOString().slice(0, 7) === report.month,
);
const spend = (funding: string) =>
	calls.filter((row) => row.funding === funding).reduce((sum, row) => sum + row.confirmedUsd, 0);
const budget = {
	status: "ready" as const,
	report: {
		...report,
		instanceTotalCostUsd: spend("INSTANCE"),
		ownProviderTotalCostUsd: spend("WORKSPACE"),
		instanceMonthlyBudgetUsd: spend("INSTANCE"),
		instanceBudgetVerdict: "EXHAUSTED" as const,
		ownProviderInUse: true,
		ownProviderBudgetChoice: "LIMIT" as const,
		ownProviderMonthlyBudgetUsd: 100,
	},
};
const work = (
	<WorkspaceNowLine
		workspaceSlug="atlas"
		queue={{ status: "ready", queue: snapshot }}
		mentoring={{
			status: "ready",
			activity: {
				asOf,
				active: [
					{
						since: ago(34),
						attempt: 1,
						operation: "TURN",
						state: "LEASED",
						models: "Spruce Mini",
						tokens: 1467,
						cost: 0.005,
					},
					{ since: ago(960), attempt: 1, operation: "TURN", state: "QUEUED", hold: "BUDGET" },
				],
				turns: 2,
				knownParticipants: 1,
				days: [],
				testDays: [],
			},
		}}
		comparisons={{
			status: "ready",
			comparisons: [
				{
					comparisonId: "9",
					startedAt: ago(81),
					running: true,
					tests: [{ startedAt: ago(81), state: "RUNNING", attempt: 1, models: "Spruce" }],
				},
			],
		}}
	/>
);
export function Overview({ visit }: { visit: Visit }) {
	const { go, back } = useJourney();
	const activity = visit.page === "Activity";
	const [range, setRange] = useState<ReviewRange>(
		REVIEW_RANGES.find((value) => value === visit.selection) ?? "7d",
	);
	const daily = activity && range === "90d";
	const period = overviewPeriod("normal", range, false, daily);
	const [, from, to] = visit.records ?? [];
	const [selection, setSelection] = useState(() => selectionOfDays(period.overview, { from, to }));
	const state = {
		status: "ready" as const,
		period,
		previous: range === "all" ? undefined : overviewPeriod("normal", range, true, daily),
		range,
		scope: scopeOf(period),
	};
	const current = workOf("normal", period, selection);
	const open = (target: ActivityPart, days?: { from?: string; to?: string }) => (
		<a
			href={`#${target}`}
			onClick={(event) => {
				event.preventDefault();
				go("Activity", range, [
					target,
					...(days?.from === undefined ? [] : [days.from, days.to ?? days.from]),
				]);
			}}
		/>
	);
	return (
		<Period value={period}>
			<div
				onClickCapture={(event) => {
					const link = event.target instanceof Element ? event.target.closest("a") : null;
					if (!link) {
						return;
					}
					if (link.hash.startsWith("#review-run-")) {
						event.preventDefault();
						const run = snapshot.head.find((row) => link.hash === `#review-run-${row.reviewId}`);
						go("Review run", run?.status === "RUNNING" ? run.reviewId : undefined);
					}
					if (link.hash.startsWith("#record-")) {
						event.preventDefault();
						const record = current.reviews.find((row) => row.id === link.hash.slice(8));
						if (record?.status === "QUEUED" || record?.status === "RUNNING") {
							go("Review run", record.status === "RUNNING" ? record.item.id : undefined);
							return;
						}
						if (record) {
							go("Records", record.item.title ?? record.item.label, [
								`${record.item.label} · ${record.status.toLowerCase()}`,
							]);
						}
					}
				}}
			>
				{activity ? (
					<WorkspaceActivityPage
						workspaceSlug="atlas"
						overviewLink={
							<a
								href="#overview"
								onClick={(event) => {
									event.preventDefault();
									back();
								}}
							/>
						}
						state={state}
						range={range}
						onRangeChange={(value) => {
							setRange(value);
							setSelection(value === "today" ? { from: 6, to: 6 } : undefined);
						}}
						selection={selection}
						onSelectionChange={(value) => {
							setSelection(value);
							if (range === "today") {
								setRange("7d");
							}
						}}
						work={current}
						budget={<WorkspaceBudgetSnapshot view={budget} />}
					/>
				) : (
					<WorkspaceOverviewPage
						workspaceSlug="atlas"
						state={{ status: "ready", overview: { ...healthy, checkedAt: asOf } }}
						setupComplete
						onRetry={() => undefined}
						now={work}
						reviewActivity={
							<WorkspaceActivitySummary
								workspaceSlug="atlas"
								state={state}
								practices={inUse("normal")}
								range={range}
								onRangeChange={setRange}
								budget={<WorkspaceBudgetLines view={budget} />}
								activityLink={open}
							/>
						}
					/>
				)}
			</div>
		</Period>
	);
}
