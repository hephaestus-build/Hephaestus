import { formatDistanceStrict } from "date-fns";
import { ChevronDownIcon, HistoryIcon } from "lucide-react";
import { connectionScope, type SyncSource } from "@/areas/context/connections/lib/settings";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import type { SyncJob, SyncJobProgress } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Pagination } from "@/components/ui/pagination";
import { DotSeparator } from "@/components/ui/separator";
import {
	TableSkeleton,
	Table,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { asDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { hasText, capitalise } from "@/lib/text";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";
import { SyncErrorTip } from "./SyncErrorTip";

import { jobDef, jobTriggerLabel, jobTypeLabel, phaseLabel } from "./sync-format";

export interface WorkspaceSyncJobsTableProps {
	entry?: SyncSource;
	jobs: SyncJob[];
	followedJobId?: number;
	state: RetainedReadState;
	page?: number;
	totalPages?: number;
	onPageChange?: (page: number) => void;
}

function formatDuration(job: SyncJob): string {
	const started = asDate(job.startedAt);
	const finished = asDate(job.finishedAt);
	if (started && finished) {
		return formatDistanceStrict(finished, started);
	}
	if (started && job.status === "RUNNING") {
		return "Running…";
	}
	return "–";
}

function formatItems(job: SyncJob): string {
	// Grouped, because a backfill's counts run to seven digits and "1234567/2000000" is a number the
	// reader has to decode rather than read.
	if (job.itemsTotal != null) {
		return `${job.itemsProcessed == null ? "–" : formatNumber(job.itemsProcessed)}/${formatNumber(job.itemsTotal)}`;
	}
	if (job.itemsProcessed != null) {
		return formatNumber(job.itemsProcessed);
	}
	return "–";
}

// The expander cell plus the six data columns — the detail row spans all of them.
const COLUMN_COUNT = 7;

function hasProgressDetail(progress: SyncJobProgress): boolean {
	return (
		progress.phase != null ||
		progress.currentStep != null ||
		progress.currentRepository != null ||
		progress.unitsCompleted != null ||
		progress.unitsTotal != null
	);
}

// A manual run has a user ID, but the client cannot resolve it to a name here.
function JobProgressPanel({ progress, entry }: { progress: SyncJobProgress; entry?: SyncSource }) {
	const { phase, currentStep, currentRepository, unitsCompleted, unitsTotal } = progress;
	const hasUnits = unitsCompleted != null || unitsTotal != null;

	return (
		<div className="bg-muted/50 p-3">
			<DescriptionList>
				{hasText(phase) && (
					<DescriptionListRow label="Phase">
						<Badge variant="secondary">{phaseLabel(phase, entry)}</Badge>
					</DescriptionListRow>
				)}
				{hasText(currentStep) && (
					<DescriptionListRow label="Step">{currentStep}</DescriptionListRow>
				)}
				{hasText(currentRepository) && (
					<DescriptionListRow label={capitalise(connectionScope(entry).one)}>
						<span className="font-mono text-xs">{currentRepository}</span>
					</DescriptionListRow>
				)}
				{hasUnits && (
					<DescriptionListRow label="Units in phase">
						<span className="tabular-nums">
							{unitsCompleted == null ? "–" : formatNumber(unitsCompleted)}
							{unitsTotal != null && ` / ${formatNumber(unitsTotal)}`}
						</span>
					</DescriptionListRow>
				)}
			</DescriptionList>
		</div>
	);
}

/**
 * The header, shared verbatim by the loading and loaded states. Keeping the real `<thead>` mounted
 * while rows load is what stops the table from growing a header row on resolve.
 */
function JobsTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead className="w-0">
					<span className="sr-only">Expand details</span>
				</TableHead>
				<TableHead>Status</TableHead>
				<TableHead>Type</TableHead>
				<TableHead>Started</TableHead>
				<TableHead>Duration</TableHead>
				<TableHead className="text-right">Records</TableHead>
				<TableHead className="w-0 text-right">
					<span className="sr-only">Error</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

/** Placeholder widths sized to the copy each column actually holds; the expander/error slots promise nothing. */
const SKELETON_COLUMNS = [null, "w-16", "w-32", "w-20", "w-12", "w-14", null];

/**
 * One job, as a disclosure.
 *
 * `Collapsible` renders as a `<tbody>` and its panel as a `<tr>`: a disclosure needs its trigger and
 * panel under one root, and the only element that can legally wrap two `<tr>`s is a `<tbody>` (a table
 * may hold many). That keeps the panel inside the real table so its columns stay aligned with the
 * header — and it is the same idiom the resources table uses, rather than a second hand-rolled
 * `useState<Set>` re-implementing the ARIA wiring the primitive already ships.
 */
function JobRow({ job, followed, entry }: { job: SyncJob; followed: boolean; entry?: SyncSource }) {
	const started = asDate(job.startedAt);
	const { progress } = job;
	const canExpand = progress !== undefined && hasProgressDetail(progress);

	const cells = (
		<TableRow data-job-id={job.id}>
			<TableCell className="w-0 pr-0">
				{canExpand && (
					<CollapsibleTrigger
						className="group"
						render={
							<Button variant="ghost" size="icon-sm" aria-label={`Show details for sync ${job.id}`}>
								<ChevronDownIcon className="size-4 transition-transform group-data-[panel-open]:rotate-180" />
							</Button>
						}
					/>
				)}
			</TableCell>
			<TableCell>
				<StatusBadge def={jobDef(job)} wrap />
				{followed && <span className="ms-2 text-xs text-muted-foreground">This run</span>}
			</TableCell>
			{/* Type and trigger are one fact read as one phrase — "Reconciliation · scheduled" — not two
			    columns, since the trigger would repeat the same word down every row of a scheduled connection. */}
			<TableCell>
				{jobTypeLabel(job.type)}
				<span className="text-muted-foreground">
					<DotSeparator inline />
					{jobTriggerLabel(job.trigger).toLowerCase()}
				</span>
			</TableCell>
			<TableCell className="text-muted-foreground">
				{started ? (
					<RelativeTime value={started} />
				) : (
					<>
						Created <RelativeTime value={job.createdAt} />
					</>
				)}
			</TableCell>
			<TableCell className="text-muted-foreground">{formatDuration(job)}</TableCell>
			<TableCell numeric className="text-muted-foreground">
				{formatItems(job)}
			</TableCell>
			<TableCell className="text-right">
				{hasText(job.errorSummary) && (
					<SyncErrorTip label={`Show error for sync ${job.id}`} message={job.errorSummary} />
				)}
			</TableCell>
		</TableRow>
	);

	if (!canExpand) {
		return <tbody>{cells}</tbody>;
	}

	return (
		<Collapsible render={<tbody />}>
			{cells}
			<CollapsibleContent render={<tr data-job-detail={job.id} />}>
				<td colSpan={COLUMN_COUNT} className="border-b p-0">
					<JobProgressPanel entry={entry} progress={progress} />
				</td>
			</CollapsibleContent>
		</Collapsible>
	);
}

/** Inspect a sync run, its progress and any error. Use the exact start time to match a run to server logs. */
export function WorkspaceSyncJobsTable({
	entry,
	jobs,
	followedJobId,
	state,
	page,
	totalPages,
	onPageChange,
}: WorkspaceSyncJobsTableProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="Couldn’t load the sync history"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}

	if (state.status === "loading") {
		return (
			<Table aria-busy aria-label="Sync jobs">
				<JobsTableHeader />
				<TableSkeleton columns={SKELETON_COLUMNS} />
			</Table>
		);
	}

	const { refreshFailure } = state;
	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert title="The sync history may be out of date" {...refreshFailure} />
	);

	if (jobs.length === 0) {
		return (
			<div className="space-y-3">
				{refreshAlert}
				<EmptyState
					icon={<HistoryIcon />}
					title="No syncs yet"
					description="Initial syncs, reconciliations and manual triggers appear here as they run."
				/>
			</div>
		);
	}

	return (
		<div className="space-y-3">
			{refreshAlert}
			<Table aria-label="Sync jobs">
				<JobsTableHeader />
				{jobs.map((job) => (
					<JobRow entry={entry} key={job.id} job={job} followed={job.id === followedJobId} />
				))}
			</Table>

			{page != null && totalPages != null && onPageChange != null && (
				<Pagination
					className="justify-end"
					page={page + 1}
					pageCount={totalPages}
					onPageChange={(next) => onPageChange(next - 1)}
				/>
			)}
		</div>
	);
}
