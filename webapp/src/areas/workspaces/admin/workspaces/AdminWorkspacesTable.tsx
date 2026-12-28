import { Link } from "@tanstack/react-router";
import {
	Building2,
	ChevronRight,
	CheckIcon,
	LockIcon,
	Settings,
	UnplugIcon,
	XIcon,
} from "lucide-react";

import type {
	AdminWorkspaceView,
	LlmBudgetVerdict,
	WorkspaceOperationalStatus,
	ServerOperations,
} from "@/api/types.gen";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";

import { Button, buttonVariants } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";

import {
	Popover,
	PopoverClose,
	PopoverContent,
	PopoverDescription,
	PopoverTitle,
	PopoverTrigger,
} from "@/components/ui/popover";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { asDate, formatUtcDayRange, formatUtcShortDay } from "@/lib/dates";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { elapsedTime, labels as stageLabels, reviewHoldReasons } from "@/lib/review-flow";

import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";
import { reviewHistory } from "./workspace-review-flow";

export interface AdminWorkspacesTableProps {
	workspaces: AdminWorkspaceView[];
	state: RetainedReadState;
	hasSearch: boolean;
	showFailures?: boolean;
	operations?: Pick<ServerOperations, "asOf" | "workspaces"> | null;
	operationalStatus?: WorkspaceOperationalStatus[] | null;
	sharedBudgets?: WorkspaceSharedBudget[] | null;
}

interface WorkspaceSharedBudget {
	workspaceSlug: string;
	spendUsd: number;
	capUsd?: number;
	unchosen: boolean;
	verdict: LlmBudgetVerdict;
}

type WorkspaceStatus = AdminWorkspaceView["status"];

/**
 * A workspace's status in words, keyed on the wire's enum so a status the server adds fails the build
 * here rather than reaching an admin as a constant name.
 */
export const WORKSPACE_STATUS_DEFS = {
	ACTIVE: {
		label: "Active",
		icon: CheckIcon,
		badgeVariant: "secondary",
		description: "The workspace is active.",
	},
	SUSPENDED: {
		label: "Suspended",
		icon: LockIcon,
		badgeVariant: "destructive",
		description: "The workspace is suspended.",
	},
	PURGED: {
		label: "Being deleted",
		icon: XIcon,
		badgeVariant: "destructive",
		description: "The workspace is being deleted.",
	},
} satisfies StatusDefs<WorkspaceStatus>;

/** A suspended workspace whose GitHub App is gone. Nobody can resume it, so it shows its own status. */
const CLOSED_WORKSPACE_DEF: StatusDef = {
	label: "Closed",
	icon: UnplugIcon,
	badgeVariant: "destructive",
	description: "The GitHub App was uninstalled, so nobody can resume the workspace here.",
};

export function adminWorkspaceStatus(workspace: AdminWorkspaceView) {
	return isClosed(workspace)
		? CLOSED_WORKSPACE_DEF
		: definitionFor(WORKSPACE_STATUS_DEFS, workspace.status);
}

function isClosed(workspace: AdminWorkspaceView) {
	return workspace.status === "SUSPENDED" && workspace.closingAt !== undefined;
}

/** A suspended workspace that is not closed is first resumed in its administration. */
export function canAppointWorkspaceOwner(workspace: AdminWorkspaceView) {
	return !workspace.hasOwner && (workspace.status === "ACTIVE" || isClosed(workspace));
}

const SKELETON_COLUMNS = ["w-32", "w-32", "w-28", "w-16", "w-28", null];
const pinned =
	"sticky start-0 z-10 min-w-28 max-w-[min(42vw,14rem)] bg-background align-middle whitespace-normal wrap-anywhere";

function WorkspacesTableHeader() {
	return (
		<TableHeader>
			<TableRow variant="static">
				<TableHead scope="col" className={pinned}>
					Workspace
				</TableHead>
				<TableHead scope="col">Needs attention</TableHead>
				<TableHead scope="col">Reviews · 30 days</TableHead>
				<TableHead scope="col" numeric>
					Members
				</TableHead>
				<TableHead scope="col" numeric>
					Shared spend this month
				</TableHead>
				<TableHead scope="col">
					<span className="sr-only">Administration</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

type History = ReturnType<typeof reviewHistory>;

function concerns(
	workspace: AdminWorkspaceView,
	status: WorkspaceOperationalStatus | undefined,
	budget: WorkspaceSharedBudget | undefined,
	history: History | undefined,
	showFailures = false,
) {
	const reasons: string[] = [];
	if (workspace.status !== "ACTIVE") {
		reasons.push(adminWorkspaceStatus(workspace).label);
	}
	if (!workspace.hasOwner && workspace.status !== "PURGED") {
		reasons.push("No owner");
	}
	for (const connection of status?.integrations ?? []) {
		const name = getProviderLabel(connection.kind);
		if (connection.refused) {
			reasons.push(`${name} refused`);
		} else if (connection.state === "DISCONNECTED") {
			reasons.push(`${name} disconnected`);
		} else if (connection.problems.length > 0) {
			reasons.push(`${name} needs attention`);
		}
	}
	if (budget?.unchosen === true) {
		reasons.push("No budget chosen");
	}
	if (budget?.verdict === "UNVERIFIABLE") {
		reasons.push("Some cost is unknown");
	}
	const flow = history?.flow;
	if (flow) {
		if (!flow.reviewModelAssigned && !flow.holds.some((h) => h.cause === "REVIEW_MODEL_UNBOUND")) {
			reasons.push("No review model assigned");
		}
		for (const hold of flow.holds) {
			if (hold.cause === "BUDGET_EXHAUSTED" && budget?.verdict === "EXHAUSTED") {
				continue;
			}
			reasons.push(definitionFor(reviewHoldReasons, hold.cause, "Reviews on hold"));
		}
		const failed = flow.hours.reduce((n, h) => n + h.failed, 0);
		const completed = flow.hours.reduce((n, h) => n + h.finished, 0);
		// A single failure in a quiet workspace should not put it ahead of a blocked queue.
		if ((showFailures && failed > 0) || (failed >= 3 && failed * 5 >= failed + completed)) {
			reasons.push(`${formatNumber(failed)} failed in 6 hours`);
		}
	}
	return reasons;
}

/**
 * Metadata only: a workspace's content is reached through its administration or a user view, never
 * listed here.
 */
export function AdminWorkspacesTable({
	workspaces,
	state,
	hasSearch,
	showFailures,
	operations,
	operationalStatus,
	sharedBudgets,
}: AdminWorkspacesTableProps) {
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load workspaces" {...state} />;
	}
	if (state.status === "loading") {
		return (
			<Table aria-busy aria-label="Workspaces">
				<WorkspacesTableHeader />
				<TableSkeleton columns={SKELETON_COLUMNS} />
			</Table>
		);
	}
	const { refreshFailure } = state;
	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert title="These workspaces may be out of date" {...refreshFailure} />
	);
	if (workspaces.length === 0) {
		return (
			<>
				{refreshAlert}
				<div className="flex flex-col items-center gap-2 py-12 text-center text-muted-foreground">
					<Building2 className="size-8" aria-hidden />
					<p className="text-sm">
						{hasSearch ? "No workspaces match your search" : "No workspaces yet"}
					</p>
				</div>
			</>
		);
	}

	const missingSpend = sharedBudgets === null ? "Could not check" : "—";
	const statusById = new Map(operationalStatus?.map((row) => [row.workspaceId, row]));
	const budgetBySlug = new Map(sharedBudgets?.map((row) => [row.workspaceSlug, row]));
	const flowById = new Map(operations?.workspaces.map((flow) => [flow.workspaceId, flow]));
	const rows = workspaces.map((workspace) => {
		const flow = flowById.get(workspace.id);
		const history = flow && operations ? reviewHistory(flow, operations.asOf) : undefined;
		const status = statusById.get(workspace.id);
		const budget = budgetBySlug.get(workspace.workspaceSlug);
		const reasons = concerns(workspace, status, budget, history, showFailures);
		const attention = reasons.length > 0 || budget?.verdict === "EXHAUSTED";
		const last = Math.max(
			...[
				flow?.lastRequestAt,
				flow?.lastCompletedAt,
				flow?.lastFeedbackAt,
				status?.lastSuccessfulSyncAt,
			].map((d) => asDate(d)?.getTime() ?? 0),
		);
		return { workspace, history, budget, reasons, attention, last };
	});
	let peak = 1;
	for (const { history } of rows) {
		if (history) {
			peak = Math.max(peak, ...history.days.map((day) => day.requested));
		}
	}
	rows.sort((a, b) => Number(b.attention) - Number(a.attention) || b.last - a.last);
	return (
		<>
			{refreshAlert}
			<Table aria-label="Workspaces" containerClassName="scroll-ps-[min(42vw,12rem)]">
				<WorkspacesTableHeader />
				<TableBody>
					{rows.map(({ workspace: ws, history, budget, reasons }) => (
						<TableRow key={ws.id}>
							<TableHead scope="row" variant="body" className={pinned}>
								<InlineLink
									tone="action"
									className="align-middle after:absolute after:inset-0"
									render={
										<Link
											to="/admin/workspaces/$workspaceId"
											params={{ workspaceId: String(ws.id) }}
										/>
									}
								>
									<ChevronRight aria-hidden className="size-4 shrink-0 text-muted-foreground" />
									{ws.displayName}
								</InlineLink>
							</TableHead>
							<TableCell className="max-w-72 whitespace-normal">
								<div className="flex flex-wrap gap-x-3 gap-y-1">
									{budget?.verdict === "EXHAUSTED" && (
										<InlineLink
											render={
												<Link
													to="/admin/workspaces/$workspaceId"
													params={{ workspaceId: String(ws.id) }}
													hash="budget"
												/>
											}
										>
											Budget used up
										</InlineLink>
									)}
									{reasons.map((reason) => (
										<span key={reason} className="text-warning">
											{reason}
										</span>
									))}
									{operationalStatus === null && <span>Could not check connections</span>}
								</div>
							</TableCell>
							<ReviewCell
								name={ws.displayName}
								history={operations === null ? null : history}
								peak={peak}
							/>
							<TableCell numeric>{formatNumber(ws.memberCount)}</TableCell>
							<TableCell numeric>
								{budget ? (
									<>
										{formatCostUsd(budget.spendUsd)}{" "}
										{budget.capUsd != null && (
											<span className="text-muted-foreground">
												of {formatCapUsd(budget.capUsd)}
											</span>
										)}
									</>
								) : (
									missingSpend
								)}
							</TableCell>
							<TableCell className="text-end">
								{ws.status === "PURGED" ? (
									<span className="text-xs whitespace-normal text-muted-foreground">
										Available when active
									</span>
								) : (
									<Link
										to="/w/$workspaceSlug/admin/settings"
										params={{ workspaceSlug: ws.workspaceSlug }}
										aria-label={`Open administration of ${ws.displayName}`}
										title="Administration"
										className={buttonVariants({ variant: "ghost", size: "icon-sm" })}
									>
										<Settings aria-hidden />
									</Link>
								)}
							</TableCell>
						</TableRow>
					))}
				</TableBody>
			</Table>
		</>
	);
}

const percent = new Intl.NumberFormat("en-US", { style: "percent", maximumFractionDigits: 1 });

function failureShare(failed: number, outcomes: number) {
	const ratio = failed / outcomes;
	if (ratio > 0 && ratio < 0.001) {
		return "<0.1%";
	}
	return ratio < 1 && ratio > 0.999 ? ">99.9%" : percent.format(ratio);
}

function ReviewCell({
	name,
	history,
	peak,
}: {
	name: string;
	history?: ReturnType<typeof reviewHistory> | null;
	peak: number;
}) {
	if (!history) {
		return (
			<TableCell className="text-muted-foreground">
				{history === null ? "Could not check" : "—"}
			</TableCell>
		);
	}
	const { flow, asOf, start, days, failed, requested, outcomes } = history;

	const active = flow.stages.filter((stage) => stage.active > 0);
	const jobs = active.reduce((sum, stage) => sum + stage.active, 0);
	const oldest = active
		.flatMap(({ since, stage }) => {
			const time = asDate(since);
			return time ? [{ time, stage }] : [];
		})
		.sort((a, b) => a.time.getTime() - b.time.getTime())[0];
	const holds = flow.holds.filter((hold) => hold.amount > 0);
	return (
		<TableCell>
			<Popover presentation="auto">
				<PopoverTrigger
					render={<Button variant="ghost" size="sm" className="-mx-2.5 tabular-nums" />}
					aria-label={`${formatNumber(requested)} review requests in 30 days for ${name}. Show daily counts`}
				>
					<span aria-hidden className="flex h-7 w-22 items-end gap-px border-b sm:w-30">
						{days.map((day) => (
							<span
								key={day.date.getTime()}
								className={
									day.requested > 0 ? "h-(--bar-height) min-h-px flex-1 bg-foreground" : "flex-1"
								}
								style={{ "--bar-height": `${(100 * day.requested) / peak}%` }}
							/>
						))}
					</span>
					{formatNumber(requested)}
				</PopoverTrigger>
				<PopoverContent className="max-h-(--available-height) w-96 overflow-auto">
					<div className="flex items-center justify-between gap-2">
						<PopoverTitle>Reviews in {name}</PopoverTitle>
						<PopoverClose
							render={<Button variant="ghost" size="icon-sm" aria-label="Close daily counts" />}
						>
							<XIcon aria-hidden />
						</PopoverClose>
					</div>
					<PopoverDescription>
						{formatUtcDayRange(start, asOf)} UTC.
						{outcomes > 0 && (
							<>
								{" "}
								<span>
									{formatNumber(failed)} of {formatNumber(outcomes)}
								</span>{" "}
								reviews failed (<span>{failureShare(failed, outcomes)}</span>).
							</>
						)}
						{flow.lastRequestAt && (
							<>
								{" "}
								Last request <RelativeTime value={flow.lastRequestAt} />.
							</>
						)}
						{jobs > 0 && (
							<>
								{" "}
								{jobs === 1 ? "1 review" : `${formatNumber(jobs)} reviews`} in progress
								{oldest && (
									<>
										{" "}
										· {definitionFor(stageLabels, oldest.stage, "In this stage")} for{" "}
										{elapsedTime(oldest.time, asOf)}
									</>
								)}
								.
							</>
						)}
						{holds.map((h) => (
							<span className="block" key={h.cause}>
								{h.amount} {h.amount === 1 ? "review" : "reviews"} on hold ·{" "}
								{definitionFor(reviewHoldReasons, h.cause, "Other reason")}
							</span>
						))}
					</PopoverDescription>
					<Table aria-label="Daily reviews" containerClassName="max-h-72 overflow-y-auto">
						<TableHeader sticky>
							<TableRow variant="static">
								<TableHead scope="col">Day</TableHead>
								<TableHead scope="col" numeric>
									Requested
								</TableHead>
								<TableHead scope="col" numeric>
									Completed
								</TableHead>
								<TableHead scope="col" numeric>
									Failed
								</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{[...days].reverse().map((day) => (
								<TableRow key={day.date.getTime()} variant="static">
									<TableHead scope="row" variant="body">
										{formatUtcShortDay(day.date)}
									</TableHead>
									<TableCell numeric>{formatNumber(day.requested)}</TableCell>
									<TableCell numeric>{formatNumber(day.completed)}</TableCell>
									<TableCell numeric>{formatNumber(day.failed)}</TableCell>
								</TableRow>
							))}
						</TableBody>
					</Table>
				</PopoverContent>
			</Popover>
		</TableCell>
	);
}
