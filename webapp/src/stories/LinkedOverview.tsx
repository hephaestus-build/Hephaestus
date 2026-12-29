import { type ComponentProps, useState } from "react";

import { WorkspaceBudgetLines } from "@/areas/ai-models/admin/usage/WorkspaceBudgetLines";
import { WorkspaceBudgetSnapshot } from "@/areas/ai-models/admin/usage/WorkspaceBudgetSnapshot";
import {
	type ActivityPart,
	type PeriodState,
	type PeriodView,
	selectionOfDays,
} from "@/areas/reviews/admin/overview/overview-period";
import { loads } from "@/areas/reviews/admin/overview/review-flow-fixtures";
import { WorkspaceActivityPage } from "@/areas/reviews/admin/overview/WorkspaceActivityPage";
import { WorkspaceActivitySummary } from "@/areas/reviews/admin/overview/WorkspaceActivitySummary";
import { Idle, InProgress } from "@/areas/reviews/admin/overview/WorkspaceNow.stories";
import { WorkspaceNowLine } from "@/areas/reviews/admin/overview/WorkspaceNowLine";
import { healthy } from "@/areas/workspaces/admin/overview/overview-fixtures";
import { WorkspaceOverviewPage } from "@/areas/workspaces/admin/overview/WorkspaceOverviewPage";
import type { LaneSelection } from "@/components/patterns/metrics/DayLanes";
import type { ReviewRange } from "@/lib/review-range";

import { inUse, overviewPeriod, scopeOf, type Workspace, workOf } from "./linked-overview-fixtures";
import { monthlyBudget } from "./overview-activity-fixtures";

const queues = {
	normal: loads.mixed,
	quiet: loads.idle,
	busy: loads.parallel,
	broken: loads.recent,
	stalled: loads.stalled,
	recovering: loads.recovering,
	criteria: loads.idle,
	course: loads.healthy,
	first: loads.first,
	documents: loads.first,
};

/** The workspaces with hundreds of reviews have caps to match. */
const large: ReadonlySet<Workspace> = new Set(["busy", "stalled", "recovering", "course"]);

/** The month's caps, with the spend of the same generated days. */
function budgetOf(workspace: Workspace) {
	const { report } = monthlyBudget("busy");
	const rows = overviewPeriod(workspace, "all").usage.models.filter(
		({ day }) => day.toISOString().slice(0, 7) === report.month,
	);
	const spent = (funding: string) =>
		rows.filter((row) => row.funding === funding).reduce((n, row) => n + row.confirmedUsd, 0);
	report.instanceTotalCostUsd = spent("INSTANCE");
	report.ownProviderTotalCostUsd = spent("WORKSPACE");
	if (large.has(workspace)) {
		report.instanceMonthlyBudgetUsd = 50;
		report.ownProviderMonthlyBudgetUsd = 1000;
	}
	return { status: "ready" as const, report };
}

function LiveLine({ workspace }: { workspace: Workspace }) {
	const current = (workspace === "normal" ? InProgress : Idle).composed.args;
	return (
		<WorkspaceNowLine
			{...current}
			workspaceSlug="orbit"
			queue={{ status: "ready", queue: queues[workspace] }}
		/>
	);
}

const earlierOf = (workspace: Workspace, range: ReviewRange, daily: boolean) =>
	range === "all" || workspace === "first"
		? undefined
		: overviewPeriod(workspace, range, true, daily);

const complete = (view: PeriodView): PeriodState => ({ status: "ready", ...view });

interface LinkedPagesProps {
	workspace: Workspace;
	/** The page that the story starts on. */
	page?: "overview" | "activity";
	initialRange?: ReviewRange;
	initialSelection?: LaneSelection;
	status?: Partial<ComponentProps<typeof WorkspaceOverviewPage>>;
	/** What the reads of the period give instead of all their figures. */
	reads?: (view: PeriodView) => PeriodState;
}

/**
 * The Overview and the page that its cards open, with the links between them. It holds what the
 * routes keep in the address: the page, the range and the selected days.
 */
export function LinkedPages({
	workspace,
	page: initialPage = "overview",
	initialRange = "30d",
	initialSelection,
	status,
	reads = complete,
}: LinkedPagesProps) {
	const [page, setPage] = useState(initialPage);
	const [range, setRange] = useState<ReviewRange>(initialRange);
	const [selection, setSelection] = useState(initialSelection);
	const daily = page === "activity" && range === "90d";
	const period = overviewPeriod(workspace, range, false, daily);
	const scope = range === "all" ? { liveOnly: true as const } : scopeOf(period);
	const state = reads({
		period,
		previous: earlierOf(workspace, range, daily),
		range,
		scope,
	});
	const open = (next: typeof page, part?: ActivityPart, days?: { from?: string; to?: string }) => (
		<a
			href={`#${part ?? next}`}
			onClick={(event) => {
				event.preventDefault();
				setPage(next);
				setSelection(
					days &&
						selectionOfDays(
							overviewPeriod(workspace, range, false, range === "90d").overview,
							days,
						),
				);
				window.requestAnimationFrame(() => {
					if (part === undefined) {
						window.scrollTo({ top: 0 });
					} else {
						document.getElementById(part)?.scrollIntoView();
					}
				});
			}}
		/>
	);
	if (page === "activity") {
		return (
			<WorkspaceActivityPage
				overviewLink={open("overview")}
				workspaceSlug="orbit"
				state={state}
				range={range}
				onRangeChange={(next) => {
					setRange(next);
					setSelection(next === "today" ? { from: 6, to: 6 } : undefined);
				}}
				selection={selection}
				onSelectionChange={(next) => {
					setSelection(next);
					if (range === "today") {
						setRange("7d");
					}
				}}
				work={workOf(workspace, period, selection)}
				budget={
					<WorkspaceBudgetSnapshot range={range} workspaceSlug="orbit" view={budgetOf(workspace)} />
				}
			/>
		);
	}
	return (
		<WorkspaceOverviewPage
			workspaceSlug="orbit"
			state={{ status: "ready", overview: healthy }}
			onRetry={() => undefined}
			setupComplete
			{...status}
			stallShownInQueue={queues[workspace].profile.flow.verdict === "STALLED"}
			now={<LiveLine workspace={workspace} />}
			reviewActivity={
				<WorkspaceActivitySummary
					workspaceSlug="orbit"
					state={state}
					practices={inUse(workspace)}
					range={range === "today" ? "7d" : range}
					onRangeChange={setRange}
					budget={
						<WorkspaceBudgetLines
							range={range === "today" ? "7d" : range}
							workspaceSlug="orbit"
							view={budgetOf(workspace)}
						/>
					}
					activityLink={(part, days) => open("activity", part, days)}
				/>
			}
		/>
	);
}
