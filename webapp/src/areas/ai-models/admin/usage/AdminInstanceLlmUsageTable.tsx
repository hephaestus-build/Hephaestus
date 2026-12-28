import { Link, type LinkOptions } from "@tanstack/react-router";
import {
	createColumnHelper,
	functionalUpdate,
	type SortingState,
	useTable,
} from "@tanstack/react-table";
import { CircleDollarSign, Info } from "lucide-react";
// oxlint-disable-next-line no-restricted-imports -- TanStack Table keys its caches on identity, which the compiler memoises as an optimisation rather than promises; each `useMemo` below says what breaks without it.
import { type ReactNode, useMemo } from "react";
import type { PanelState } from "@/lib/panel-state";

import { cn } from "cn";
import type { AdminWorkspaceLlmUsage, LlmBudgetChoice, LlmUnmeasuredUsage } from "@/api/types.gen";
import { CAP_STATE_DEFS, type CapState } from "@/areas/ai-models/vocabulary/cap-state-defs";
import type { Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import {
	type DataTableFeatures,
	dataTableFeatures,
} from "@/components/patterns/results/data-table";
import { DataTableHeader, DataTableCells } from "@/components/patterns/results/DataTableHeader";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { Pagination } from "@/components/ui/pagination";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableRow,
} from "@/components/ui/table";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

import { CapIsNotMonthScoped } from "./CapIsNotMonthScoped";
import { CapMeter, capState } from "./CapMeter";
import { type Fx, FxAmount, FxDisclosure, FxSpendLine, spendConversion } from "./fx";
import { MoneyCell } from "./MoneyCell";
import { PurseHeading, PurseLeaf } from "./PurseHeading";
import {
	type AdminInstanceUsageView,
	INSTANCE_USAGE_SEARCH_MAX_LENGTH,
	INSTANCE_USAGE_SORTS,
	type InstanceUsageSort,
} from "./usage-search";
import {
	breakdownSpend,
	type BudgetProjection,
	budgetUsedPercent,
	FIRST_COLUMN,
	formatDayLabel,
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
export interface AdminInstanceLlmUsageTableProps {
	usage: PanelState<{ rows: AdminWorkspaceLlmUsage[] }>;
	month: string;
	/** When the report arrived. A cached report keeps its original number of elapsed days. */
	asOf: number;
	fx?: Fx;
	/** UTC. The verdicts read *current* caps, so only the current month can show a real pause. */
	isCurrentMonth: boolean;
	view: AdminInstanceUsageView;
	onViewChange: (patch: Partial<AdminInstanceUsageView>) => void;
	workspaceLink: (slug: string) => LinkOptions | undefined;
	onEditSharedModelBudget: (workspace: AdminWorkspaceLlmUsage) => void;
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
	const percent = isCurrentMonth ? budgetUsedPercent(spend, cap) : undefined;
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

function sharedModelPace(rows: AdminWorkspaceLlmUsage[], month: string, asOf: Date) {
	const estimates = new Map<string, BudgetProjection>();
	let next: { workspace: AdminWorkspaceLlmUsage; reachedOn: Date; cost: number } | undefined;
	for (const workspace of rows) {
		const { instanceTotalCostUsd: spend, instanceMonthlyBudgetUsd: budget } = workspace;
		// The monthly report has no daily rows. A single use cannot establish a recurring pace.
		if (
			workspace.instancePaused ||
			workspace.instanceBudgetVerdict !== "WITHIN" ||
			workspace.instanceBudgetChoice !== "LIMIT" ||
			workspace.instanceUnmeasured.calls > 0 ||
			workspace.events < 2 ||
			budget == null ||
			budget <= spend
		) {
			continue;
		}
		const projection = projectBudget(spend, budget, month, asOf);
		if (!projection) {
			continue;
		}
		estimates.set(workspace.workspaceSlug, projection);
		const { reachedOn, projectedMonthEndUsd } = projection;
		if (reachedOn && (!next || reachedOn < next.reachedOn)) {
			next = { workspace, reachedOn, cost: projectedMonthEndUsd };
		}
	}
	return { estimates, next };
}

function shareOfSpend(spend: number, total: number) {
	const percent = Math.round((spend / total) * 100);
	if (percent === 0 && spend > 0) {
		return "<1%";
	}
	return percent === 100 && spend < total ? ">99%" : `${percent}%`;
}

/** The provider cap is read-only here by design: it is the workspace's own money. */
export function AdminInstanceLlmUsageTable({
	usage,
	month,
	asOf,
	fx,
	isCurrentMonth,
	view,
	onViewChange,
	workspaceLink,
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
	// Both comparisons use all workspaces, including those outside the current search or page.
	const sharedSpend = breakdownSpend(rows, "SHARED");
	// Each budget cell reads the same projection map. Keep its identity stable for the column cache.
	const pace = useMemo(
		() => (isCurrentMonth ? sharedModelPace(rows, month, new Date(asOf)) : undefined),
		[rows, month, asOf, isCurrentMonth],
	);
	const nextBudget = pace?.next;
	const nextLink = nextBudget && workspaceLink(nextBudget.workspace.workspaceSlug);

	// The column model cache is keyed by array identity.
	const columns = useMemo(
		() =>
			columnHelper.columns([
				columnHelper.accessor("displayName", {
					id: "workspace",
					header: "Workspace",
					cell: ({ row }) => {
						const { displayName, workspaceSlug } = row.original;
						const link = workspaceLink(workspaceSlug);
						return (
							<>
								<div className="font-medium">
									{link === undefined ? (
										displayName
									) : (
										<InlineLink render={<Link {...link} />}>{displayName}</InlineLink>
									)}
								</div>
								<div className="font-mono text-xs text-muted-foreground">{workspaceSlug}</div>
							</>
						);
					},
					meta: { className: cn(FIRST_COLUMN, "w-full min-w-28 wrap-anywhere whitespace-normal") },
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
											{purse === "SHARED" && sharedSpend > 0 && rows.length > 1 && (
												<div className="text-xs text-muted-foreground">
													{shareOfSpend(getValue(), sharedSpend)} of confirmed spend
												</div>
											)}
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
										<PurseLeaf purse={purse}>
											{isCurrentMonth
												? CAP_HELP[purse].header
												: `Current ${CAP_HELP[purse].header.toLowerCase()}`}
										</PurseLeaf>
									</HelpHeader>
								),
								cell: ({ row }) => (
									<CapCell
										purse={purse}
										usage={capUsage(row.original, purse, isCurrentMonth)}
										label={CAP_HELP[purse].meter}
										workspace={row.original.displayName}
										projection={
											purse === "SHARED"
												? pace?.estimates.get(row.original.workspaceSlug)
												: undefined
										}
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
							isCurrentMonth={isCurrentMonth}
							onEditSharedModelBudget={onEditSharedModelBudget}
						/>
					),
				}),
			]),
		[
			purses,
			fx,
			isCurrentMonth,
			onEditSharedModelBudget,
			workspaceLink,
			sharedSpend,
			rows.length,
			pace,
		],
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
			<EmptyState
				icon={<CircleDollarSign />}
				title="No workspaces on this instance yet"
				description="Usage appears here after you create a workspace."
			/>
		);
	}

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
				{nextBudget && (
					<p className="text-sm wrap-anywhere">
						<strong className="font-medium">Next shared-model budget at risk</strong>
						{" · "}
						{nextLink ? (
							<InlineLink
								tone="prose"
								render={
									<Link
										{...nextLink}
										aria-label={`${nextBudget.workspace.displayName} usage details`}
									/>
								}
							>
								{nextBudget.workspace.displayName}
							</InlineLink>
						) : (
							nextBudget.workspace.displayName
						)}{" "}
						could reach {formatCapUsd(nextBudget.workspace.instanceMonthlyBudgetUsd)} around{" "}
						{formatDayLabel(nextBudget.reachedOn)}. At this daily average, a full month would cost
						about {formatCostUsd(nextBudget.cost)}
						<FxAmount conversion={spendConversion(nextBudget.cost, fx)} />.
					</p>
				)}
				<FilterToolbar hasFilter={hasFilter} onReset={() => onViewChange({ q: "", page: 0 })}>
					<Label htmlFor="instance-usage-search" className="sr-only">
						Search workspaces
					</Label>
					<SearchInput
						id="instance-usage-search"
						className="w-full sm:w-72"
						placeholder="Search by name…"
						maxLength={INSTANCE_USAGE_SEARCH_MAX_LENGTH}
						value={view.q}
						onChange={(event) => table.setGlobalFilter(event.target.value)}
					/>
				</FilterToolbar>
				{!isCurrentMonth && <CapIsNotMonthScoped subject="budget" />}
				<Table bordered aria-busy={loading || undefined}>
					<TableCaption className="sr-only">
						Per-workspace AI spend for the selected month
					</TableCaption>
					<DataTableHeader table={table} />
					{loading ? (
						<TableSkeleton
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
									<DataTableCells cells={row.getVisibleCells()} />
								</TableRow>
							))}
						</TableBody>
					)}
				</Table>
				<Pagination
					page={page + 1}
					pageCount={pageCount}
					onPageChange={(next) => onViewChange({ page: next - 1 })}
				/>
			</div>

			{hasConversion && <FxDisclosure fx={fx} isCurrentMonth={isCurrentMonth} />}
		</div>
	);
}

interface RowActionsProps {
	workspace: AdminWorkspaceLlmUsage;
	isCurrentMonth: boolean;
	onEditSharedModelBudget: (workspace: AdminWorkspaceLlmUsage) => void;
}

function RowActions({ workspace, isCurrentMonth, onEditSharedModelBudget }: RowActionsProps) {
	if (!isCurrentMonth) {
		return null;
	}
	const budgetAction =
		unchosenState(workspace.instanceBudgetChoice) == null ? "Change budget" : "Choose budget";
	return (
		<div className="flex justify-end gap-2">
			<Button
				variant="outline"
				size="sm"
				// Must start with the visible label for speech control (WCAG SC 2.5.3).
				aria-label={`${budgetAction} for ${workspace.displayName} (shared models)`}
				onClick={() => onEditSharedModelBudget(workspace)}
			>
				{budgetAction}
			</Button>
		</div>
	);
}

function UnmeasuredSpendLine({ unmeasured }: { unmeasured: LlmUnmeasuredUsage }) {
	const text = unmeasuredSpendText(unmeasured);
	if (text == null) {
		return null;
	}
	return (
		<div className="ms-auto max-w-48 text-xs font-normal whitespace-normal text-muted-foreground tabular-nums">
			{text}
		</div>
	);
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
	projection?: BudgetProjection;
}

function CapCell({ purse, usage, label, workspace, projection }: CapCellProps) {
	const { percent } = usage;
	return (
		<div className="ml-auto flex min-w-34 flex-col items-end gap-1">
			{usage.cap == null ? (
				<CapAbsent choice={usage.choice} />
			) : (
				<>
					<MoneyCell>{formatCapUsd(usage.cap)}</MoneyCell>
					{percent !== undefined && (
						<>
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
					{projection && (
						<span className="max-w-40 text-xs whitespace-normal text-muted-foreground">
							{formatCostUsd(projection.projectedMonthEndUsd)} at this pace by month end
						</span>
					)}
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
