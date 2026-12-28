import { Link } from "@tanstack/react-router";
import { CircleDollarSign } from "lucide-react";
import { lazy, type ReactNode, Suspense } from "react";

import type { LlmUnmeasuredUsage, WorkspaceLlmUsageReport } from "@/api/types.gen";
import { CAP_STATE_DEFS, type CapState } from "@/areas/ai-models/vocabulary/cap-state-defs";
import { PURSE_DEFS, type Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import { StatTile } from "@/components/patterns/metrics/StatTile";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import { BudgetExhaustedAlert } from "./BudgetExhaustedAlert";

import { BudgetNotChosenAlert } from "./BudgetNotChosenAlert";
import { BudgetPaceAlert } from "./BudgetPaceAlert";
import { CapIsNotMonthScoped } from "./CapIsNotMonthScoped";
import { CapMeter, capState } from "./CapMeter";
import { ExpiredDetailsNote } from "./ExpiredDetailsNote";
import {
	type Fx,
	FxApprox,
	type FxConversion,
	FxDisclosure,
	spendConversion,
	spendOfCapConversion,
} from "./fx";
import { LlmUsageByDayTable, LlmUsageByJobTypeTable } from "./LlmUsageBreakdownTables";
import { UnavailableCostAlert } from "./UnavailableCostAlert";
import { usageAlerts } from "./usage-alerts";
import {
	budgetUsedPercent,
	dailySpendMatchesTotal,
	spendOf,
	formatMonthLabel,
	hasBreakdown,
	hasExpiredDetails,
	purseCap,
	pursesOf,
	type UnchosenState,
	unchosenState,
	unmeasuredOf,
	unmeasuredSpendText,
	workspaceBudgetProjection,
} from "./usage-utils";

const WorkspaceUsageTrend = lazy(async () => import("./WorkspaceUsageTrend"));

export interface WorkspaceUsageReportProps {
	report: WorkspaceLlmUsageReport;
	monthPicker?: ReactNode;
	/** The explorer puts the tables beside the cache details after the review list. */
	deferNumbers?: boolean;
	month: string;
	isCurrentMonth: boolean;
	workspaceSlug: string;
	onEditOwnProviderCap: () => void;
	/** The instant the projection is measured against. */
	now: Date;
	previous?: WorkspaceLlmUsageReport;
}

export function WorkspaceUsageReport({
	monthPicker,
	deferNumbers = false,
	report,
	month,
	isCurrentMonth,
	workspaceSlug,
	onEditOwnProviderCap,
	now,
	previous,
}: WorkspaceUsageReportProps) {
	const shared = purseCap(report, "SHARED");
	const provider = purseCap(report, "OWN_PROVIDER");
	const sharedSpend = shared.spendUsd;
	const providerSpend = provider.spendUsd;
	const sharedBudget = shared.capUsd;
	const providerCap = provider.capUsd;
	const sharedPercent = budgetUsedPercent(sharedSpend, sharedBudget);
	const providerPercent = budgetUsedPercent(providerSpend, providerCap);
	const providerPaused = isCurrentMonth && provider.paused;
	const sharedPaused = isCurrentMonth && shared.paused;
	const providerState = capState(providerPercent, providerPaused, isCurrentMonth);
	const sharedState = capState(sharedPercent, sharedPaused, isCurrentMonth);
	const hasTables = hasBreakdown(report);
	const hasUsage = hasTables || sharedSpend > 0 || providerSpend > 0;
	const purses = pursesOf(report);
	const trend = (purse: Purse) =>
		hasTables && dailySpendMatchesTotal(report, purse) && spendOf(report, purse) > 0 ? (
			<Suspense fallback={<Skeleton className="h-36 w-full" />}>
				<WorkspaceUsageTrend report={report} purse={purse} now={now} previous={previous} />
			</Suspense>
		) : null;
	const usesOwnProvider = purses.includes("OWN_PROVIDER");
	const providerUnchosen = unchosenState(provider.choice);
	const providerCapAction =
		providerUnchosen == null ? "Change provider cap" : "Choose provider cap";

	const fx: Fx = report.fx;
	const sharedTitleFx =
		sharedBudget == null
			? spendConversion(sharedSpend, fx)
			: spendOfCapConversion(sharedSpend, sharedBudget, fx);
	const providerTitleFx =
		providerCap == null
			? spendConversion(providerSpend, fx)
			: spendOfCapConversion(providerSpend, providerCap, fx);
	const hasConversion = sharedTitleFx != null || providerTitleFx != null;

	const alerts = [
		providerPaused && (
			<BudgetExhaustedAlert
				key="paused-own"
				scope="own"
				verdict={provider.verdict}
				month={month}
				context="usage"
				workspaceSlug={workspaceSlug}
				onEditOwnProviderCap={onEditOwnProviderCap}
			/>
		),
		sharedPaused && (
			<BudgetExhaustedAlert
				key="paused-shared"
				scope="shared"
				verdict={shared.verdict}
				month={month}
				context="usage"
				workspaceSlug={workspaceSlug}
			/>
		),
		...usageAlerts(report, isCurrentMonth).map((alert) => {
			if (alert.kind === "BUDGET_NOT_CHOSEN") {
				return (
					<BudgetNotChosenAlert
						key={`not-chosen-${alert.purse}`}
						purse={alert.purse}
						subjectName={null}
					/>
				);
			}
			if (alert.kind === "NEAR_CAP") {
				return (
					<BudgetPaceAlert
						key={alert.purse}
						purse={alert.purse}
						subjectName={null}
						percent={alert.percent}
						spendUsd={alert.spendUsd}
						capUsd={alert.capUsd}
						projection={workspaceBudgetProjection(report, alert.purse, now)}
						fx={fx}
					/>
				);
			}
			return (
				<UnavailableCostAlert key="unavailable-cost" uses={alert.uses}>
					Set rates for your own models in <AiModelsLink workspaceSlug={workspaceSlug} />. For
					shared models, ask an instance admin.
				</UnavailableCostAlert>
			);
		}),
	].filter((alert) => alert !== false);

	return (
		<div className="space-y-8">
			{alerts.length > 0 && <div className="space-y-4">{alerts}</div>}

			<Section
				title={isCurrentMonth ? "Spend this month" : `Spend in ${formatMonthLabel(month)}`}
				actions={
					<div className="flex flex-wrap items-center gap-2">
						{monthPicker}
						{isCurrentMonth && usesOwnProvider ? (
							<Button variant="outline" size="sm" onClick={onEditOwnProviderCap}>
								{providerCapAction}
							</Button>
						) : undefined}
					</div>
				}
			>
				<div className="grid gap-4 md:grid-cols-2">
					<PurseTile
						purse="SHARED"
						trend={trend("SHARED")}
						spendUsd={sharedSpend}
						capUsd={sharedBudget}
						titleFx={sharedTitleFx}
						unmeasured={unmeasuredOf(report, "SHARED")}
						meterLabel="Shared-model budget used"
						paused={sharedPaused}
						state={sharedState}
						unchosen={unchosenState(shared.choice)}
						unpriced={isCurrentMonth && shared.verdict === "UNVERIFIABLE"}
					/>
					{usesOwnProvider ? (
						<PurseTile
							purse="OWN_PROVIDER"
							trend={trend("OWN_PROVIDER")}
							spendUsd={providerSpend}
							capUsd={providerCap}
							titleFx={providerTitleFx}
							unmeasured={unmeasuredOf(report, "OWN_PROVIDER")}
							meterLabel="Your provider cap used"
							paused={providerPaused}
							state={providerState}
							unchosen={providerUnchosen}
							unpriced={isCurrentMonth && provider.verdict === "UNVERIFIABLE"}
						/>
					) : (
						<StatTile
							variant="muted"
							icon={<PurseIcon purse="OWN_PROVIDER" />}
							title={PURSE_DEFS.OWN_PROVIDER.label}
							value={formatCostUsd(0)}
						>
							<p className="text-sm text-muted-foreground">
								Work on a provider you connect in <AiModelsLink workspaceSlug={workspaceSlug} /> is
								billed to your own account and shows here.
							</p>
						</StatTile>
					)}
				</div>
				{isCurrentMonth &&
					!providerPaused &&
					!sharedPaused &&
					(sharedBudget != null || (usesOwnProvider && providerCap != null)) && (
						<p className="text-sm text-muted-foreground">
							At the cap, new calls on that budget pause until the cap changes or the next month
							starts in UTC.
						</p>
					)}
				{hasExpiredDetails(report, purses, isCurrentMonth) && (
					<ExpiredDetailsNote hasTables={hasTables} />
				)}
				{!isCurrentMonth && <CapIsNotMonthScoped subject="cap" />}
			</Section>

			{hasTables && !deferNumbers && <MonthlyNumbers report={report} />}
			{!hasUsage && (
				<EmptyState
					icon={<CircleDollarSign />}
					title={`No AI usage in ${formatMonthLabel(month)}`}
					description="Spend appears here after practice reviews or conversations use a model."
					action={
						<Link
							to="/w/$workspaceSlug/models"
							params={{ workspaceSlug }}
							className={buttonVariants({ variant: "outline", size: "sm" })}
						>
							Open AI models
						</Link>
					}
				/>
			)}

			{hasConversion && <FxDisclosure fx={fx} isCurrentMonth={isCurrentMonth} />}
		</div>
	);
}

function AiModelsLink({ workspaceSlug }: { workspaceSlug: string }) {
	return (
		<Link
			to="/w/$workspaceSlug/models"
			params={{ workspaceSlug }}
			className="underline underline-offset-4"
		>
			AI models
		</Link>
	);
}

function PurseIcon({ purse }: { purse: Purse }) {
	const Icon = PURSE_DEFS[purse].icon;
	return <Icon className="size-4 text-muted-foreground" aria-hidden />;
}

function TileLine({ children }: { children: ReactNode }) {
	return <p className="text-sm text-muted-foreground tabular-nums">{children}</p>;
}

interface PurseTileProps {
	trend: ReactNode;
	purse: Purse;
	spendUsd: number;
	capUsd: number | undefined;
	titleFx: FxConversion | null;
	/** Calls whose usage was not measured: their upper bound shows apart from the spend. */
	unmeasured: LlmUnmeasuredUsage;
	meterLabel: string;
	paused: boolean;
	state: CapState | null;
	/** A budget that no person chose: its badge names it, and its line says who chooses. */
	unchosen: UnchosenState | null;
	unpriced: boolean;
}

function PurseTile({
	trend,
	purse,
	spendUsd,
	capUsd,
	titleFx,
	unmeasured,
	meterLabel,
	paused,
	state,
	unchosen,
	unpriced,
}: PurseTileProps) {
	// The shared purse's own line names its chooser, so the description would say it twice.
	const showsDescription = purse === "OWN_PROVIDER" || unchosen == null;
	const unmeasuredText = unmeasuredSpendText(unmeasured);
	return (
		<StatTile
			icon={<PurseIcon purse={purse} />}
			title={PURSE_DEFS[purse].label}
			value={formatCostUsd(spendUsd)}
			qualifier={capUsd == null ? undefined : `of ${formatCapUsd(capUsd)}`}
			detail={
				<>
					{titleFx != null && (
						<TileLine>
							<FxApprox conversion={titleFx} />
						</TileLine>
					)}
					{unmeasuredText != null && <TileLine>{unmeasuredText}</TileLine>}
					{capUsd == null && (
						<TileLine>
							{unchosen == null ? "No limit" : CAP_STATE_DEFS[purse][unchosen].description}
						</TileLine>
					)}
					{showsDescription && <TileLine>{PURSE_DEFS[purse].description}</TileLine>}
				</>
			}
		>
			{capUsd == null && unchosen != null && (
				<span className="flex flex-wrap gap-1.5">
					<StatusBadge def={CAP_STATE_DEFS[purse][unchosen]} wrap />
				</span>
			)}
			{capUsd != null && (
				<div className="space-y-2">
					<CapMeter
						percent={budgetUsedPercent(spendUsd, capUsd)}
						paused={paused}
						spendUsd={spendUsd}
						capUsd={capUsd}
						label={meterLabel}
					/>
					<div className="flex flex-wrap items-center justify-between gap-2">
						<span className="text-sm text-muted-foreground tabular-nums">
							{Math.round(budgetUsedPercent(spendUsd, capUsd))}% used
						</span>
						<span className="flex flex-wrap gap-1.5">
							{state != null && <StatusBadge def={CAP_STATE_DEFS[purse][state]} />}
							{unpriced && <StatusBadge def={CAP_STATE_DEFS[purse].UNPRICED} />}
						</span>
					</div>
				</div>
			)}
			{trend}
		</StatTile>
	);
}

export function MonthlyNumbers({ report }: { report: WorkspaceLlmUsageReport }) {
	const purses = pursesOf(report);
	return (
		<Collapsible>
			<CollapsibleSummary>All numbers</CollapsibleSummary>
			<CollapsibleContent>
				<div className="space-y-6 pt-3">
					<Section title="By run type">
						<LlmUsageByJobTypeTable report={report} purses={purses} />
					</Section>

					<Section title="By day" id="daily-spend">
						{report.byDay.length === 0 ? (
							<EmptyState icon={<CircleDollarSign />} title="No daily breakdown yet" />
						) : (
							<LlmUsageByDayTable report={report} purses={purses} />
						)}
					</Section>
				</div>
			</CollapsibleContent>
		</Collapsible>
	);
}
