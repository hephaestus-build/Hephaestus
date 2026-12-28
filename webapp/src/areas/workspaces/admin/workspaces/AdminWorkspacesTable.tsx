import { Link } from "@tanstack/react-router";
import {
	Building2,
	ChevronRight,
	CheckIcon,
	LockIcon,
	Settings,
	TriangleAlert,
	UnplugIcon,
	XIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import type {
	AdminWorkspaceView,
	LlmBudgetVerdict,
	WorkspaceOperationalStatus,
	ServerOperations,
} from "@/api/types.gen";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Meter } from "@/components/ui/meter";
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
import { asDate, formatDate, formatUtcDayRange, formatUtcShortDay } from "@/lib/dates";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { elapsedTime, labels as stageLabels, reviewHoldReasons } from "@/lib/review-flow";
import { hasText } from "@/lib/text";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";
import { reviewHistory } from "./workspace-review-flow";

export interface AdminWorkspacesTableProps {
	workspaces: AdminWorkspaceView[];
	state: RetainedReadState;
	hasSearch: boolean;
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

function formatCreatedAt(value: AdminWorkspaceView["createdAt"]): string {
	const date = asDate(value);
	return date ? formatDate(date) : "—";
}

const SKELETON_COLUMNS = ["w-28", "w-32", "w-14", "w-20", "w-20", "w-12", "w-28", "w-32", null];
const pinned =
	"sticky start-0 z-10 min-w-[min(42vw,10rem)] max-w-[min(42vw,12rem)] bg-background whitespace-normal wrap-anywhere";

function WorkspacesTableHeader() {
	return (
		<TableHeader>
			<TableRow variant="static">
				<TableHead scope="col" className={pinned}>
					Workspace
				</TableHead>
				<TableHead scope="col">
					Review requests
					<br />
					30 days
				</TableHead>
				<TableHead scope="col" numeric>
					Failed
					<br />
					30 days
				</TableHead>
				<TableHead scope="col">Reviews now</TableHead>
				<TableHead scope="col">Owner</TableHead>
				<TableHead scope="col" numeric>
					Members
				</TableHead>
				<TableHead scope="col">
					Connections
					<br />
					Last successful sync
				</TableHead>
				<TableHead scope="col" className="whitespace-normal">
					Shared budget this month
				</TableHead>
				<TableHead scope="col">
					<span className="sr-only">Administration</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

/**
 * Metadata only: a workspace's content is reached through its administration or a user view, never
 * listed here.
 */
export function AdminWorkspacesTable({
	workspaces,
	state,
	hasSearch,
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

	const ownerless = workspaces.filter(canAppointWorkspaceOwner).length;
	const flowById = new Map(operations?.workspaces.map((flow) => [flow.workspaceId, flow]));
	const rows = workspaces.map((workspace) => {
		const flow = flowById.get(workspace.id);
		const history = flow && operations ? reviewHistory(flow, operations.asOf) : undefined;
		return { workspace, history };
	});
	let peak = 1;
	for (const { history } of rows) {
		if (history) {
			peak = Math.max(peak, ...history.days.map((day) => day.requested));
		}
	}
	const statusById = new Map(operationalStatus?.map((row) => [row.workspaceId, row]));
	const budgetBySlug = new Map(sharedBudgets?.map((row) => [row.workspaceSlug, row]));

	return (
		<>
			{refreshAlert}
			{ownerless > 0 && (
				<Alert variant="warning">
					<TriangleAlert aria-hidden />
					<AlertTitle>
						{ownerless === 1
							? "1 workspace has no active owner"
							: `${ownerless} workspaces have no active owner`}
					</AlertTitle>
					<AlertDescription>
						{ownerless === 1
							? "Nobody can delete it or change who owns it. Appoint one of its current members as the owner."
							: "Nobody can delete them or change who owns them. Appoint a current member of each as its owner."}
					</AlertDescription>
				</Alert>
			)}
			<Table aria-label="Workspaces" containerClassName="scroll-ps-[min(42vw,12rem)]">
				<WorkspacesTableHeader />
				<TableBody>
					{rows.map(({ workspace: ws, history }) => (
						<TableRow key={ws.id}>
							<TableHead scope="row" variant="body" className={pinned}>
								<InlineLink
									tone="action"
									className="after:absolute after:inset-0"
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
								<div className="ms-5 text-xs font-normal text-muted-foreground">
									{ws.workspaceSlug} ·{" "}
									{ws.status === "ACTIVE" ? (
										<span>{adminWorkspaceStatus(ws).label}</span>
									) : (
										<StatusBadge def={adminWorkspaceStatus(ws)} wrap />
									)}
									<div>Created {formatCreatedAt(ws.createdAt)}</div>
								</div>
							</TableHead>
							<ReviewCells
								name={ws.displayName}
								history={operations === null ? null : history}
								peak={peak}
							/>
							<TableCell className="max-w-36 min-w-24 wrap-anywhere whitespace-normal">
								{ws.hasOwner || ws.status === "PURGED" ? (
									(ws.ownerLogin ?? "—")
								) : (
									<span className="text-warning">No active owner</span>
								)}
							</TableCell>
							<TableCell numeric>{formatNumber(ws.memberCount)}</TableCell>
							<WorkspaceOperationalCells
								workspace={ws}
								status={operationalStatus === null ? null : statusById.get(ws.id)}
								shared={sharedBudgets === null ? null : budgetBySlug.get(ws.workspaceSlug)}
							/>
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

function ReviewCells({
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
			<TableCell colSpan={3} className="text-muted-foreground">
				{history === null ? "Could not check" : "—"}
			</TableCell>
		);
	}
	const { flow, asOf, start, days, failed, requested, outcomes } = history;
	const recentFailures = flow.hours.reduce((sum, hour) => sum + hour.failed, 0);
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
		<>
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
							{formatUtcDayRange(start, asOf)} UTC. The failure rate includes only completed and
							failed reviews.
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
				<div className="mt-1 max-w-40 text-xs whitespace-normal text-muted-foreground">
					{flow.lastRequestAt ? (
						<>
							Last <RelativeTime value={flow.lastRequestAt} />
						</>
					) : (
						"None recorded"
					)}
				</div>
			</TableCell>
			<TableCell numeric>
				{outcomes === 0 ? (
					"—"
				) : (
					<>
						<span className={failed > 0 ? "text-destructive" : undefined}>
							{failureShare(failed, outcomes)}
						</span>
						<div className="text-xs text-muted-foreground">
							{formatNumber(failed)} of {formatNumber(outcomes)}
						</div>
						{recentFailures > 0 && (
							<div className="text-xs text-destructive">
								{formatNumber(recentFailures)} in the last 6 hours
							</div>
						)}
					</>
				)}
			</TableCell>
			<TableCell className="max-w-40 min-w-28 whitespace-normal">
				{!flow.reviewModelAssigned &&
					!flow.holds.some((hold) => hold.cause === "REVIEW_MODEL_UNBOUND") && (
						<p className="text-warning">No review model assigned</p>
					)}
				{jobs === 0 && holds.length === 0 && flow.reviewModelAssigned && (
					<span className="text-muted-foreground">—</span>
				)}
				{jobs > 0 && (
					<div>
						{jobs === 1 ? "1 job" : `${formatNumber(jobs)} jobs`}
						{oldest && (
							<div className="text-xs text-muted-foreground">
								{definitionFor(stageLabels, oldest.stage, "In this stage")} ·{" "}
								{elapsedTime(oldest.time, asOf)}
							</div>
						)}
					</div>
				)}
				{holds.map((hold) => (
					<p className="text-warning" key={hold.cause}>
						{formatNumber(hold.amount)} {hold.amount === 1 ? "change" : "changes"} on hold ·{" "}
						{definitionFor(reviewHoldReasons, hold.cause, "Other reason")}
					</p>
				))}
			</TableCell>
		</>
	);
}

function WorkspaceOperationalCells({
	workspace,
	status,
	shared,
}: {
	workspace: AdminWorkspaceView;
	status?: WorkspaceOperationalStatus | null;
	shared?: WorkspaceSharedBudget | null;
}) {
	const emptyStatus = status === null ? "Could not check" : "—";
	let budget: ReactNode = shared === null ? "Could not check" : "—";
	if (shared != null) {
		let limit = shared.unchosen ? "No budget chosen" : "No limit";
		if (shared.capUsd != null) {
			limit = `of ${formatCapUsd(shared.capUsd)}`;
		}
		budget = (
			<div className="grid gap-1.5 tabular-nums">
				<div className="flex flex-wrap justify-between gap-x-3">
					<span>
						{formatCostUsd(shared.spendUsd)}{" "}
						<span className="text-xs text-muted-foreground">confirmed</span>
					</span>
					<span className={shared.unchosen ? "text-warning" : "text-muted-foreground"}>
						{limit}
					</span>
				</div>
				{shared.capUsd != null && shared.capUsd > 0 && (
					<Meter
						value={shared.spendUsd}
						max={shared.capUsd}
						locale="en-US"
						aria-label={`Shared budget for ${workspace.displayName}`}
						getValueLabel={() => `${formatCostUsd(shared.spendUsd)} confirmed ${limit}`}
					/>
				)}
				{shared.verdict === "EXHAUSTED" && (
					<InlineLink
						render={
							<Link
								to="/admin/workspaces/$workspaceId"
								params={{ workspaceId: String(workspace.id) }}
								hash="budget"
							/>
						}
					>
						Limit reached
					</InlineLink>
				)}
				{shared.verdict === "UNVERIFIABLE" && (
					<p className="text-xs text-warning">Some cost is unknown</p>
				)}
			</div>
		);
	}
	return (
		<>
			<TableCell className="max-w-56 whitespace-normal">
				{status == null && emptyStatus}
				{status?.integrations.length === 0 && "—"}
				{status != null && status.integrations.length > 0 && (
					<ul className="flex flex-wrap gap-x-3 gap-y-1">
						{status.integrations.map((connection) => {
							const Icon = getProviderIcon(connection.kind);
							return (
								<li key={connection.kind} className="flex items-center gap-1">
									<Icon aria-hidden className="size-4 shrink-0" />
									<span className={connection.refused ? "text-destructive" : undefined}>
										{getProviderLabel(connection.kind)}
										{connection.refused && " · Refused"}
										{!connection.refused &&
											connection.state === "DISCONNECTED" &&
											" · Disconnected"}
										{!connection.refused &&
											connection.state === "ACTIVE" &&
											connection.problems.length > 0 &&
											" · Needs attention"}
									</span>
								</li>
							);
						})}
					</ul>
				)}
				{hasText(workspace.providerType) &&
					(workspace.accountLogin !== workspace.workspaceSlug ||
						status?.integrations.some(
							(connection) => connection.kind === workspace.providerType,
						) !== true) && (
						<div className="text-xs wrap-anywhere text-muted-foreground">
							<span>{getProviderLabel(workspace.providerType, "Another provider")}</span> ·{" "}
							{workspace.accountLogin}
						</div>
					)}
				{status && (
					<div className="text-xs text-muted-foreground">
						<RelativeTime value={status.lastSuccessfulSyncAt} fallback="No sync recorded" />
					</div>
				)}
			</TableCell>
			<TableCell className="min-w-36 whitespace-normal">{budget}</TableCell>
		</>
	);
}
