import { Link } from "@tanstack/react-router";
import {
	createColumnHelper,
	FlexRender,
	functionalUpdate,
	type SortingState,
	useTable,
} from "@tanstack/react-table";
import { ChevronDown, ChevronRight, CircleDollarSign, Info, Search } from "lucide-react";
// oxlint-disable-next-line no-restricted-imports -- TanStack Table keys its caches on identity, which the compiler memoises as an optimisation rather than promises; each `useMemo` below says what breaks without it.
import { type ReactNode, useMemo } from "react";
import type { PanelState } from "@/components/common/panel-state";

import { cn } from "cn";
import type {
	AdminWorkspaceLlmUsage,
	LlmBudgetChoice,
	LlmUnmeasuredUsage,
	WorkspaceLlmUsageReport,
} from "@/api/types.gen";
import { CAP_STATE_DEFS, type CapState } from "@/areas/ai-models/vocabulary/cap-state-defs";
import type { Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import { type DataTableFeatures, dataTableFeatures } from "@/components/common/data-table";
import { DataTableHeader } from "@/components/common/DataTableHeader";
import { FilterToolbar } from "@/components/common/FilterToolbar";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { StatusBadge } from "@/components/common/StatusBadge";
import { TablePagination } from "@/components/common/TablePagination";
import { TableRowsSkeleton } from "@/components/common/TableRowsSkeleton";
import { Section } from "@/components/layout/Section";
import { Button } from "@/components/ui/button";
import {
	Empty,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { InputGroup, InputGroupAddon, InputGroupInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCaption, TableCell, TableRow } from "@/components/ui/table";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

import { BudgetNotChosenAlert } from "./BudgetNotChosenAlert";
import { BudgetPaceAlert } from "./BudgetPaceAlert";
import { CapIsNotMonthScoped } from "./CapIsNotMonthScoped";
import { CapMeter, capState } from "./CapMeter";
import { ExpiredDetailsNote } from "./ExpiredDetailsNote";
import { type Fx, FxDisclosure, FxSpendLine, spendConversion } from "./fx";
import { LlmUsageByDayTable, LlmUsageByJobTypeTable } from "./LlmUsageBreakdownTables";
import { MoneyCell } from "./MoneyCell";
import { PurseHeading, PurseLeaf } from "./PurseHeading";
import { UnavailableCostAlert } from "./UnavailableCostAlert";
import { usageAlerts } from "./usage-alerts";
import {
	type AdminInstanceUsageView,
	INSTANCE_USAGE_SEARCH_MAX_LENGTH,
	INSTANCE_USAGE_SORTS,
	type InstanceUsageSort,
} from "./usage-search";
import {
	budgetUsedPercent,
	FIRST_COLUMN,
	hasBreakdown,
	hasExpiredDetails,
	projectBudget,
	purseCap,
	unchosenState,
	unmeasuredOf,
	unmeasuredSpendText,
	pursesOf,
} from "./usage-utils";

export const INSTANCE_USAGE_PAGE_SIZE = 25;

// TanStack Table caches data by array identity; share the loading fallback.
const NO_WORKSPACES: AdminWorkspaceLlmUsage[] = [];
type UsageDetail = PanelState<{ report: WorkspaceLlmUsageReport }>;
export interface AdminInstanceLlmUsageTableProps {
	usage: PanelState<{ rows: AdminWorkspaceLlmUsage[] }>;
	/** ISO `yyyy-MM`. */
	month: string;
	/** The instant the projection is measured against. */
	now: Date;
	fx?: Fx;
	/** UTC. The verdicts read *current* caps, so only the current month can show a real pause. */
	isCurrentMonth: boolean;
	view: AdminInstanceUsageView;
	onViewChange: (patch: Partial<AdminInstanceUsageView>) => void;
	expandedWorkspaceSlug: string | null;
	detail: UsageDetail;
	onToggleDetails: (workspace: AdminWorkspaceLlmUsage) => void;
	onEditSharedModelBudget: (workspace: AdminWorkspaceLlmUsage) => void;
}

function detailPanelId(workspaceSlug: string): string {
	return `workspace-usage-details-${workspaceSlug}`;
}

/**
 * One money stream (shared models or the workspace's provider) measured against its own cap. The two
 * streams are different people's money and are never summed.
 */
interface CapUsage {
	cap?: number;
	spend: number;
	/** Share of the cap consumed. Can exceed 100. */
	percent?: number;
	paused: boolean;
	/** `undefined` for a provider that is not in use. */
	choice: LlmBudgetChoice | undefined;
	states: CapState[];
}

function capUsage(row: AdminWorkspaceLlmUsage, purse: Purse, isCurrentMonth: boolean): CapUsage {
	const { capUsd: cap, spendUsd: spend, verdict, choice, ...live } = purseCap(row, purse);
	const paused = isCurrentMonth && live.paused;
	const percent = budgetUsedPercent(spend, cap);
	const state = capState(percent, paused, isCurrentMonth);
	const unchosen = unchosenState(choice);
	const unpriced = isCurrentMonth && verdict === "UNVERIFIABLE";
	return {
		cap,
		spend,
		percent,
		paused,
		choice,
		states: [
			...(unchosen == null ? [] : [unchosen]),
			...(state == null ? [] : [state]),
			...(unpriced ? ["UNPRICED" as const] : []),
		],
	};
}

const columnHelper = createColumnHelper<DataTableFeatures, AdminWorkspaceLlmUsage>();

const CAP_HELP: Record<Purse, { header: string; help: string; meter: string }> = {
	SHARED: {
		header: "Budget",
		help: "The monthly limit you choose on the spend you pay for: an amount or No limit.",
		meter: "Shared-model budget",
	},
	OWN_PROVIDER: {
		header: "Cap",
		help: "The workspace’s own money. Only its admins choose this cap.",
		meter: "Provider cap",
	},
};

function shownSort(
	sort: InstanceUsageSort,
	desc: boolean,
	showsOwnProvider: boolean,
): SortingState {
	return sort === "ownProviderSpend" && !showsOwnProvider
		? [{ id: "sharedSpend", desc: true }]
		: [{ id: sort, desc }];
}

/** The provider cap is read-only here by design: it is the workspace's own money. */
export function AdminInstanceLlmUsageTable({
	usage,
	month,
	now,
	fx,
	isCurrentMonth,
	view,
	onViewChange,
	expandedWorkspaceSlug,
	detail,
	onToggleDetails,
	onEditSharedModelBudget,
}: AdminInstanceLlmUsageTableProps) {
	const rows = usage.status === "ready" ? usage.rows : NO_WORKSPACES;
	const loading = usage.status === "loading";
	const purses = pursesOf({ ownProviderInUse: rows.some((row) => row.ownProviderInUse) });
	const showsOwnProvider = purses.includes("OWN_PROVIDER");
	// TanStack Table republishes controlled state; stable sorting identity avoids rewriting it on every render.
	const sorting = useMemo(
		() => shownSort(view.sort, view.desc, showsOwnProvider),
		[view.sort, view.desc, showsOwnProvider],
	);
	// The row model cache is keyed by data-array identity.
	const data = useMemo(
		() => [...rows].sort((a, b) => a.displayName.localeCompare(b.displayName)),
		[rows],
	);

	// The column model cache is keyed by array identity.
	const columns = useMemo(
		() =>
			columnHelper.columns([
				columnHelper.accessor("displayName", {
					id: "workspace",
					header: "Workspace",
					cell: ({ row }) => (
						<>
							<div className="font-medium">{row.original.displayName}</div>
							<div className="font-mono text-xs text-muted-foreground">
								{row.original.workspaceSlug}
							</div>
						</>
					),
					meta: { className: cn(FIRST_COLUMN, "w-full") },
				}),
				...purses.map((purse) =>
					columnHelper.group({
						id: purse,
						header: () => <PurseHeading purse={purse} />,
						columns: columnHelper.columns([
							columnHelper.accessor(
								(row) =>
									purse === "SHARED" ? row.instanceTotalCostUsd : row.ownProviderTotalCostUsd,
								{
									id: purse === "SHARED" ? "sharedSpend" : "ownProviderSpend",
									header: () => <PurseLeaf purse={purse}>Spend</PurseLeaf>,
									cell: ({ getValue, row }) => (
										<>
											<MoneyCell>{formatCostUsd(getValue())}</MoneyCell>
											<FxSpendLine usd={getValue()} fx={fx} />
											<UnmeasuredSpendLine unmeasured={unmeasuredOf(row.original, purse)} />
										</>
									),
									enableGlobalFilter: false,
									sortDescFirst: true,
									meta: { numeric: true },
								},
							),
							columnHelper.display({
								id: purse === "SHARED" ? "sharedCap" : "ownProviderCap",
								header: () => (
									<HelpHeader help={CAP_HELP[purse].help}>
										<PurseLeaf purse={purse}>{CAP_HELP[purse].header}</PurseLeaf>
									</HelpHeader>
								),
								cell: ({ row }) => (
									<CapCell
										purse={purse}
										usage={capUsage(row.original, purse, isCurrentMonth)}
										label={CAP_HELP[purse].meter}
										workspace={row.original.displayName}
									/>
								),
								meta: { numeric: true },
							}),
						]),
					}),
				),
				columnHelper.accessor("events", {
					id: "runs",
					header: "Uses",
					cell: ({ getValue }) => formatNumber(getValue()),
					enableGlobalFilter: false,
					sortDescFirst: true,
					meta: { numeric: true },
				}),
				columnHelper.display({
					id: "actions",
					header: () => <span className="sr-only">Actions</span>,
					cell: ({ row }) => (
						<RowActions
							workspace={row.original}
							isExpanded={expandedWorkspaceSlug === row.original.workspaceSlug}
							isCurrentMonth={isCurrentMonth}
							onToggleDetails={onToggleDetails}
							onEditSharedModelBudget={onEditSharedModelBudget}
						/>
					),
				}),
			]),
		[purses, fx, isCurrentMonth, expandedWorkspaceSlug, onToggleDetails, onEditSharedModelBudget],
	);

	const table = useTable({
		features: dataTableFeatures,
		data,
		columns,
		onSortingChange: (updater) => {
			const [next] = functionalUpdate(updater, sorting);
			const sort = INSTANCE_USAGE_SORTS.find((id) => id === next?.id) ?? "sharedSpend";
			onViewChange({ sort, desc: next?.desc ?? true, page: 0 });
		},
		onGlobalFilterChange: (updater) => {
			// The library types `globalFilter` as `any`, so the value is narrowed on the way back out.
			const next: unknown = functionalUpdate(updater, view.q.trim());
			onViewChange({ q: typeof next === "string" ? next : "", page: 0 });
		},
		state: { sorting, globalFilter: view.q.trim() },
	});
	const matching = table.getPrePaginatedRowModel().rows;
	const pageCount = Math.max(1, Math.ceil(matching.length / INSTANCE_USAGE_PAGE_SIZE));
	const page = Math.min(view.page, pageCount - 1);

	if (usage.status === "error") {
		return (
			<QueryErrorAlert
				error={usage.error}
				title="We could not load AI usage"
				pending={usage.pending}
				onRetry={usage.onRetry}
			/>
		);
	}
	if (rows.length === 0 && !loading) {
		return (
			<Empty variant="outlined">
				<EmptyHeader>
					<EmptyMedia variant="icon">
						<CircleDollarSign />
					</EmptyMedia>
					<EmptyTitle>No workspaces on this instance yet</EmptyTitle>
					<EmptyDescription>Usage appears here after you create a workspace.</EmptyDescription>
				</EmptyHeader>
			</Empty>
		);
	}

	// Detail lives *beside* the table, not in a `colSpan` row: nested, its breakdown tables would open
	// a horizontal scroller inside the table's — two-dimensional scrolling (WCAG 2.2 SC 1.4.10).
	const expandedRow = rows.find((row) => row.workspaceSlug === expandedWorkspaceSlug);
	const hasConversion = rows.some(
		(row) =>
			spendConversion(row.instanceTotalCostUsd, fx) != null ||
			spendConversion(row.ownProviderTotalCostUsd, fx) != null,
	);
	const visibleRows = matching.slice(
		page * INSTANCE_USAGE_PAGE_SIZE,
		(page + 1) * INSTANCE_USAGE_PAGE_SIZE,
	);
	const hasFilter = view.q.trim() !== "";

	return (
		<div className="space-y-8">
			<div className="space-y-4">
				<FilterToolbar hasFilter={hasFilter} onReset={() => onViewChange({ q: "", page: 0 })}>
					<InputGroup className="w-full sm:w-72">
						<Label htmlFor="instance-usage-search" className="sr-only">
							Search workspaces
						</Label>
						<InputGroupAddon>
							<Search aria-hidden />
						</InputGroupAddon>
						<InputGroupInput
							id="instance-usage-search"
							type="search"
							placeholder="Search by name…"
							maxLength={INSTANCE_USAGE_SEARCH_MAX_LENGTH}
							value={view.q}
							onChange={(event) => table.setGlobalFilter(event.target.value)}
						/>
					</InputGroup>
				</FilterToolbar>
				{!isCurrentMonth && <CapIsNotMonthScoped subject="budget" />}
				<Table bordered>
					<TableCaption className="sr-only">
						Per-workspace AI spend for the selected month
					</TableCaption>
					<DataTableHeader table={table} />
					{loading ? (
						<TableRowsSkeleton
							rows={5}
							columns={table.getVisibleLeafColumns().map((column) => ({
								width: column.id === "actions" ? null : "w-16",
								numeric: column.columnDef.meta?.numeric,
								className: column.columnDef.meta?.className,
							}))}
						/>
					) : (
						<TableBody>
							{visibleRows.length === 0 && (
								<TableRow variant="static">
									<TableCell
										colSpan={table.getVisibleLeafColumns().length}
										className="h-24 text-center text-muted-foreground"
									>
										No workspaces match your search
									</TableCell>
								</TableRow>
							)}
							{visibleRows.map((row) => (
								<TableRow key={row.id} variant="static">
									{row.getVisibleCells().map((cell) => {
										const { meta } = cell.column.columnDef;
										return (
											<TableCell
												key={cell.id}
												numeric={meta?.numeric}
												className={cn(meta?.numeric === true && "text-right", meta?.className)}
											>
												<FlexRender cell={cell} />
											</TableCell>
										);
									})}
								</TableRow>
							))}
						</TableBody>
					)}
				</Table>
				<TablePagination
					page={page}
					totalPages={pageCount}
					onPageChange={(next) => onViewChange({ page: next })}
				/>
			</div>

			{expandedRow != null && (
				<WorkspaceUsageDetails
					workspace={expandedRow}
					detail={detail}
					fx={fx}
					month={month}
					now={now}
					isCurrentMonth={isCurrentMonth}
				/>
			)}

			{hasConversion && <FxDisclosure fx={fx} isCurrentMonth={isCurrentMonth} />}
		</div>
	);
}

interface RowActionsProps {
	workspace: AdminWorkspaceLlmUsage;
	isExpanded: boolean;
	isCurrentMonth: boolean;
	onToggleDetails: (workspace: AdminWorkspaceLlmUsage) => void;
	onEditSharedModelBudget: (workspace: AdminWorkspaceLlmUsage) => void;
}

function RowActions({
	workspace,
	isExpanded,
	isCurrentMonth,
	onToggleDetails,
	onEditSharedModelBudget,
}: RowActionsProps) {
	const budgetAction =
		unchosenState(workspace.instanceBudgetChoice) == null ? "Change budget" : "Choose budget";
	return (
		<div className="flex justify-end gap-2">
			<Button
				variant="outline"
				size="sm"
				aria-expanded={isExpanded}
				// The panel is unmounted while collapsed; a constant IDREF would dangle.
				aria-controls={isExpanded ? detailPanelId(workspace.workspaceSlug) : undefined}
				aria-label={`Details for ${workspace.displayName}`}
				onClick={() => onToggleDetails(workspace)}
			>
				{isExpanded ? <ChevronDown aria-hidden /> : <ChevronRight aria-hidden />}
				Details
			</Button>
			{/* Current month only: a budget is not month-scoped, so editing one from a closed month
			    would quietly change what runs today. */}
			{isCurrentMonth && (
				<Button
					variant="outline"
					size="sm"
					// Must start with the visible label for speech control (WCAG SC 2.5.3).
					aria-label={`${budgetAction} for ${workspace.displayName} (shared models)`}
					onClick={() => onEditSharedModelBudget(workspace)}
				>
					{budgetAction}
				</Button>
			)}
		</div>
	);
}

interface WorkspaceUsageDetailsProps {
	workspace: AdminWorkspaceLlmUsage;
	detail: UsageDetail;
	/** The table's own rate, not the detail report's: nothing enforces that the two responses agree. */
	fx: Fx;
	month: string;
	now: Date;
	isCurrentMonth: boolean;
}

function WorkspaceUsageDetails({
	workspace,
	detail,
	fx,
	month,
	now,
	isCurrentMonth,
}: WorkspaceUsageDetailsProps) {
	const report = detail.status === "ready" ? detail.report : undefined;
	const purses = pursesOf(workspace);
	const alerts = report == null ? [] : usageAlerts(report, isCurrentMonth);
	const detailsExpired = report != null && hasExpiredDetails(report, purses, isCurrentMonth);
	const hasTables = report == null || hasBreakdown(report) || !detailsExpired;
	return (
		<Section
			id={detailPanelId(workspace.workspaceSlug)}
			title={workspace.displayName}
			description="Usage details"
			size="lg"
			className="space-y-6 border-t pt-6"
		>
			{detail.status === "error" ? (
				<QueryErrorAlert
					error={detail.error}
					title={`We could not load usage details for ${workspace.displayName}`}
					pending={detail.pending}
					onRetry={detail.onRetry}
				/>
			) : (
				<div className="space-y-8">
					{alerts.length > 0 && (
						<div className="space-y-4">
							{alerts.map((alert) => {
								if (alert.kind === "BUDGET_NOT_CHOSEN") {
									return (
										<BudgetNotChosenAlert
											key={`not-chosen-${alert.purse}`}
											purse={alert.purse}
											subjectName={workspace.displayName}
										/>
									);
								}
								if (alert.kind === "NEAR_CAP") {
									return (
										<BudgetPaceAlert
											key={alert.purse}
											purse={alert.purse}
											subjectName={workspace.displayName}
											percent={alert.percent}
											spendUsd={alert.spendUsd}
											capUsd={alert.capUsd}
											projection={projectBudget(alert.spendUsd, alert.capUsd, month, now)}
											fx={fx}
										/>
									);
								}
								return (
									<UnavailableCostAlert key="unavailable-cost" uses={alert.uses}>
										Set rates for shared models in{" "}
										<Link to="/admin/models" className="underline underline-offset-4">
											AI models
										</Link>
										. {workspace.displayName}’s admins set rates for its own models.
									</UnavailableCostAlert>
								);
							})}
						</div>
					)}
					{detailsExpired && <ExpiredDetailsNote hasTables={hasTables} />}
					{hasTables && (
						<>
							<Section level={3} title="By use">
								<LlmUsageByJobTypeTable report={report} purses={purses} />
							</Section>
							<Section level={3} title="By day">
								<LlmUsageByDayTable report={report} purses={purses} />
							</Section>
						</>
					)}
				</div>
			)}
		</Section>
	);
}

function UnmeasuredSpendLine({ unmeasured }: { unmeasured: LlmUnmeasuredUsage }) {
	const text = unmeasuredSpendText(unmeasured);
	if (text == null) {
		return null;
	}
	return <div className="text-xs font-normal text-muted-foreground tabular-nums">{text}</div>;
}

interface HelpHeaderProps {
	children: ReactNode;
	help: string;
}

/** `min-h-6` is SC 2.5.8's 24 px minimum target — a header line box alone leaves the trigger short. */
function HelpHeader({ children, help }: HelpHeaderProps) {
	return (
		<Tooltip>
			<TooltipTrigger className="inline-flex min-h-6 cursor-help items-center gap-1 font-medium">
				{children}
				<Info className="size-3" aria-hidden />
			</TooltipTrigger>
			<TooltipContent>{help}</TooltipContent>
		</Tooltip>
	);
}

interface CapCellProps {
	purse: Purse;
	usage: CapUsage;
	label: string;
	workspace: string;
}

function CapCell({ purse, usage, label, workspace }: CapCellProps) {
	const percent = usage.percent ?? 0;
	return (
		<div className="ml-auto flex min-w-28 flex-col items-end gap-1">
			{usage.cap == null ? (
				<CapAbsent choice={usage.choice} />
			) : (
				<>
					<MoneyCell>{formatCapUsd(usage.cap)}</MoneyCell>
					<CapMeter
						percent={percent}
						paused={usage.paused}
						spendUsd={usage.spend}
						capUsd={usage.cap}
						label={`${label} used by ${workspace}`}
					/>
					<span className="text-xs text-muted-foreground">{Math.round(percent)}% used</span>
				</>
			)}
			{usage.states.map((state) => (
				<StatusBadge key={state} def={CAP_STATE_DEFS[purse][state]} wrap />
			))}
		</div>
	);
}

/** A cell without an amount. A budget that no person chose says so in its badge, below. */
function CapAbsent({ choice }: { choice: LlmBudgetChoice | undefined }) {
	if (choice === undefined) {
		return <span className="text-muted-foreground">—</span>;
	}
	return choice === "NO_LIMIT" ? <span className="text-muted-foreground">No limit</span> : null;
}
