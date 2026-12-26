import { Link } from "@tanstack/react-router";
import { CircleDollarSign } from "lucide-react";
import type { ReactNode } from "react";

import type { LlmUnmeasuredUsage, WorkspaceLlmUsageReport } from "@/api/types.gen";
import { BudgetExhaustedAlert } from "@/areas/ai-models/admin/workspace-llm/BudgetExhaustedAlert";
import { CAP_STATE_DEFS, type CapState } from "@/areas/ai-models/vocabulary/cap-state-defs";
import { PURSE_DEFS, type Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import { StatTile } from "@/components/common/StatTile";
import { StatusBadge } from "@/components/common/StatusBadge";
import { Section } from "@/components/layout/Section";
import { Button, buttonVariants } from "@/components/ui/button";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { formatCapUsd, formatCostUsd } from "@/lib/money";

import { BudgetNotChosenAlert } from "./BudgetNotChosenAlert";
import { BudgetPaceAlert } from "./BudgetPaceAlert";
import { CapIsNotMonthScoped } from "./CapIsNotMonthScoped";
import { CapMeter, capState } from "./CapMeter";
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
	breakdownSpend,
	spendOf,
	formatMonthLabel,
	projectBudget,
	purseCap,
	pursesOf,
	type UnchosenState,
	unchosenState,
	unmeasuredOf,
	unmeasuredSpendText,
} from "./usage-utils";

export interface WorkspaceUsageReportProps {
	report: WorkspaceLlmUsageReport;
	month: string;
	isCurrentMonth: boolean;
	workspaceSlug: string;
	onEditOwnProviderCap: () => void;
	/** The instant the projection is measured against. */
	now: Date;
}

export function WorkspaceUsageReport({
	report,
	month,
	isCurrentMonth,
	workspaceSlug,
	onEditOwnProviderCap,
	now,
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
	const hasUsage =
		report.byJobType.length > 0 || report.byDay.length > 0 || sharedSpend > 0 || providerSpend > 0;
	const purses = pursesOf(report);
	const hasBreakdown = report.byJobType.length > 0 || report.byDay.length > 0;
	const hasSpendOutsideBreakdown =
		isCurrentMonth &&
		purses.some((purse) => breakdownSpend(report.byJobType, purse) < spendOf(report, purse));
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
						projection={projectBudget(alert.spendUsd, alert.capUsd, month, now)}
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
					isCurrentMonth && usesOwnProvider ? (
						<Button variant="outline" size="sm" onClick={onEditOwnProviderCap}>
							{providerCapAction}
						</Button>
					) : undefined
				}
			>
				<div className="grid gap-4 md:grid-cols-2">
					<PurseTile
						purse="SHARED"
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
				{hasSpendOutsideBreakdown && (
					<p className="text-sm text-muted-foreground">
						Calls still count toward this month’s spend after their details expire.
						{hasBreakdown && " The tables include only calls with saved details."}
					</p>
				)}
				{!isCurrentMonth && <CapIsNotMonthScoped subject="cap" />}
			</Section>

			{hasBreakdown ? (
				<>
					<Section title="By use">
						<LlmUsageByJobTypeTable report={report} purses={purses} />
					</Section>

					<Section title="By day">
						{report.byDay.length === 0 ? (
							<Empty variant="outlined">
								<EmptyHeader>
									<EmptyMedia variant="icon">
										<CircleDollarSign />
									</EmptyMedia>
									<EmptyTitle>No daily breakdown yet</EmptyTitle>
								</EmptyHeader>
							</Empty>
						) : (
							<LlmUsageByDayTable report={report} purses={purses} />
						)}
					</Section>
				</>
			) : hasUsage ? null : (
				<Empty variant="outlined">
					<EmptyHeader>
						<EmptyMedia variant="icon">
							<CircleDollarSign />
						</EmptyMedia>
						<EmptyTitle>No AI usage in {formatMonthLabel(month)}</EmptyTitle>
						<EmptyDescription>
							Spend appears here after practice reviews or conversations use a model.
						</EmptyDescription>
					</EmptyHeader>
					<EmptyContent>
						<Link
							to="/w/$workspaceSlug/admin/models"
							params={{ workspaceSlug }}
							className={buttonVariants({ variant: "outline", size: "sm" })}
						>
							Open AI models
						</Link>
					</EmptyContent>
				</Empty>
			)}

			{hasConversion && <FxDisclosure fx={fx} isCurrentMonth={isCurrentMonth} />}
		</div>
	);
}

function AiModelsLink({ workspaceSlug }: { workspaceSlug: string }) {
	return (
		<Link
			to="/w/$workspaceSlug/admin/models"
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
		</StatTile>
	);
}
