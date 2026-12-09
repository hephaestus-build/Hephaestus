import type { VariantProps } from "class-variance-authority";
import { formatDistanceStrict } from "date-fns";
import { AlertCircleIcon, ChevronDownIcon, HistoryIcon } from "lucide-react";
import { definitionFor } from "@/components/common/status-def";

import type { SyncJob } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { cn } from "cn";
import { DotSeparator } from "@/components/common/DotSeparator";
import { FOCUS_RING } from "@/components/common/focus";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { TablePagination } from "@/components/common/TablePagination";
import { TableRowsSkeleton } from "@/components/common/TableRowsSkeleton";
import { Badge, type badgeVariants } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import {
	Empty,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { HoverCard, HoverCardContent, HoverCardTrigger } from "@/components/ui/hover-card";
import { Table, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { asDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import {
	jobStatusLabel,
	jobTriggerLabel,
	jobTypeLabel,
	jobProgress,
	phaseLabel,
	type SyncJobProgress,
} from "./sync-format";

type BadgeVariant = NonNullable<VariantProps<typeof badgeVariants>["variant"]>;

export const STATUS_VARIANT = {
	PENDING: "secondary",
	RUNNING: "default",
	SUCCEEDED: "success",
	SUCCEEDED_WITH_WARNINGS: "warning",
	FAILED: "destructive",
	CANCELLED: "secondary",
} satisfies Record<string, BadgeVariant>;

export interface WorkspaceSyncJobsTableProps {
	jobs: SyncJob[];
	followedJobId?: number;
	loading?: boolean;
	isError?: boolean;
	error?: unknown;
	onRetry?: () => void;
	pending: boolean;
	/** Reading the jobs again failed; the jobs last read stay, with the failure above them. */
	refreshFailure?: RefreshFailure;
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
		return `${formatNumber(job.itemsProcessed ?? 0)}/${formatNumber(job.itemsTotal)}`;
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

/**
 * The last progress report the job persisted, as a labelled detail list.
 *
 * Deliberately absent: "Triggered by". `triggeredByUserId` ships on every manual job, but it is an
 * account id and this client has no endpoint that resolves one to a person — there is no account
 * lookup in the generated API at all. Rendering "Triggered by 42" would answer the accountability
 * question with a number the admin still has to go look up by hand, so the field stays unrendered.
 * The Type column already says *how* the job started; only *who* is missing.
 */
function JobProgressPanel({ progress }: { progress: SyncJobProgress }) {
	const { phase, currentStep, currentRepository, unitsCompleted, unitsTotal } = progress;
	const hasUnits = unitsCompleted != null || unitsTotal != null;

	return (
		<dl className="grid grid-cols-[8rem_1fr] gap-x-4 gap-y-1 bg-muted/30 px-2 py-2 text-sm">
			{hasText(phase) && (
				<>
					<dt className="text-muted-foreground">Phase</dt>
					<dd>
						<Badge variant="secondary">{phaseLabel(phase)}</Badge>
					</dd>
				</>
			)}
			{hasText(currentStep) && (
				<>
					<dt className="text-muted-foreground">Step</dt>
					{/* The step is a whole sentence and the point of the panel, so it wraps here rather than
					    truncating — the row above is where space is scarce, not this one. */}
					<dd className="wrap-anywhere">{currentStep}</dd>
				</>
			)}
			{hasText(currentRepository) && (
				<>
					<dt className="text-muted-foreground">Resource</dt>
					<dd className="font-mono text-xs">{currentRepository}</dd>
				</>
			)}
			{hasUnits && (
				<>
					<dt className="text-muted-foreground">Units in phase</dt>
					<dd className="tabular-nums">
						{(unitsCompleted == null ? undefined : formatNumber(unitsCompleted)) ?? "–"}
						{unitsTotal != null && ` / ${formatNumber(unitsTotal)}`}
					</dd>
				</>
			)}
		</dl>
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
function JobRow({ job, followed }: { job: SyncJob; followed: boolean }) {
	const started = asDate(job.startedAt) ?? asDate(job.createdAt);
	const progress = jobProgress(job);
	const canExpand = hasProgressDetail(progress);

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
				<Badge variant={definitionFor(STATUS_VARIANT, job.status, "outline")}>
					{jobStatusLabel(job.status)}
				</Badge>
				{followed && <span className="ml-2 text-xs text-muted-foreground">This run</span>}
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
				<RelativeTime value={started} />
			</TableCell>
			<TableCell className="text-muted-foreground">{formatDuration(job)}</TableCell>
			<TableCell numeric className="text-right text-muted-foreground">
				{formatItems(job)}
			</TableCell>
			<TableCell className="text-right">
				{hasText(job.errorSummary) && (
					<HoverCard>
						<HoverCardTrigger
							render={
								<button
									type="button"
									aria-label={`Show error for sync ${job.id}`}
									className={cn("inline-flex cursor-help rounded-sm", FOCUS_RING)}
								/>
							}
						>
							<AlertCircleIcon className="size-4 text-destructive" aria-hidden />
						</HoverCardTrigger>
						<HoverCardContent className="w-80 wrap-anywhere">{job.errorSummary}</HoverCardContent>
					</HoverCard>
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
					<JobProgressPanel progress={progress} />
				</td>
			</CollapsibleContent>
		</Collapsible>
	);
}

export function WorkspaceSyncJobsTable({
	jobs,
	followedJobId,
	loading = false,
	isError = false,
	error,
	onRetry,
	pending,
	refreshFailure,
	page,
	totalPages,
	onPageChange,
}: WorkspaceSyncJobsTableProps) {
	if (isError) {
		return (
			<QueryErrorAlert
				error={error}
				title="We could not load the sync history"
				pending={pending}
				onRetry={onRetry}
			/>
		);
	}

	if (loading) {
		return (
			<Table aria-label="Sync jobs">
				<JobsTableHeader />
				<TableRowsSkeleton columns={SKELETON_COLUMNS} rows={5} />
			</Table>
		);
	}

	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert title="The sync history may be out of date" {...refreshFailure} />
	);

	if (jobs.length === 0) {
		return (
			<div className="space-y-3">
				{refreshAlert}
				<Empty variant="outlined">
					<EmptyHeader>
						<EmptyMedia variant="icon">
							<HistoryIcon />
						</EmptyMedia>
						<EmptyTitle>No syncs yet</EmptyTitle>
						<EmptyDescription>
							Initial syncs, reconciliations and manual triggers appear here as they run.
						</EmptyDescription>
					</EmptyHeader>
				</Empty>
			</div>
		);
	}

	return (
		<div className="space-y-3">
			{refreshAlert}
			<Table aria-label="Sync jobs">
				<JobsTableHeader />
				{jobs.map((job) => (
					<JobRow key={job.id} job={job} followed={job.id === followedJobId} />
				))}
			</Table>

			{page != null && totalPages != null && onPageChange != null && (
				<TablePagination
					className="justify-end"
					page={page}
					totalPages={totalPages}
					onPageChange={onPageChange}
				/>
			)}
		</div>
	);
}
