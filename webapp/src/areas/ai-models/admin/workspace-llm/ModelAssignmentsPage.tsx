import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { type ReactElement, type ReactNode, useId, useState } from "react";
import { actorDisplay, changeSummary } from "@/areas/operations/admin/audit/config-audit-format";
import { groupsOf } from "@/areas/reviews/admin/overview/resource-groups";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { DocLink } from "@/components/patterns/details/DocLink";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { weekBuckets } from "@/components/patterns/metrics/week-buckets";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { useNow } from "@/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { modelActivity } from "./model-activity";

import type {
	ModelAssignment,
	ModelAssignmentRequest,
	RecentModelUsage,
	ConfigAuditEntryView,
	AvailableLlmModel,
	WorkspaceLlmUsageReport,
} from "@/api/types.gen";
import { purseCap } from "@/areas/ai-models/admin/usage/usage-utils";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import type { LoadState } from "@/lib/panel-state";

import {
	UNKNOWN_MODEL_PURPOSE_DEF,
	MODEL_PURPOSE_DEFS,
	MODEL_PURPOSES,
	type ModelPurpose,
	isModelPurpose,
} from "@/areas/ai-models/vocabulary/model-purpose-defs";
import { ModelKindMark } from "@/areas/ai-models/vocabulary/ModelKindMark";
import {
	PURPOSE_STATUS_DEFS,
	type PurposeStatus,
	purposeStatus,
} from "@/areas/ai-models/vocabulary/purpose-status-defs";
import { AiMark } from "@/components/icons/AiMark";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	type DataHandlingTier,
	DATA_HANDLING_DEFS,
	DATA_HANDLING_TIERS,
	UNKNOWN_DATA_HANDLING_DEF,
	MEMBER_AI_CHOICE_DEFS,
} from "@/components/practice-vocabulary/data-handling-defs";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";

import { BudgetExhaustedAlert } from "@/areas/ai-models/admin/usage/BudgetExhaustedAlert";
import { ModelAssignmentEditor, modelOf } from "./ModelAssignmentEditor";

export interface BindingTarget {
	purpose: ModelPurpose;
	tier: DataHandlingTier;
}

export function bindingTargetKey({ purpose, tier }: BindingTarget): string {
	return `${purpose}:${tier}`;
}

export type BindingWrite = "SAVE" | "CLEAR";

interface PurposeGroup {
	rule: string;
	title: string;

	purposes: ModelPurpose[];
}

const REVIEWS_GROUP: PurposeGroup = {
	title: "Reviews and conversations",
	rule: "No AI turns off reviews and mentoring.",
	purposes: MODEL_PURPOSES,
};

interface TierColumn {
	/** The member’s ceiling while in use, or a saved assignment’s tier while reviews are off. */
	tier: DataHandlingTier;
	label: string;
	icon: StatusDef["icon"];
}

const TIER_COLUMNS: readonly TierColumn[] = [
	{
		tier: "IN_HOUSE",
		label: MEMBER_AI_CHOICE_DEFS.IN_HOUSE_ONLY.label,
		icon: MEMBER_AI_CHOICE_DEFS.IN_HOUSE_ONLY.icon,
	},
	{
		tier: "CLOUD",
		label: MEMBER_AI_CHOICE_DEFS.CLOUD.label,
		icon: MEMBER_AI_CHOICE_DEFS.CLOUD.icon,
	},
];

const ROW_GRID = "md:grid-cols-[minmax(11rem,1fr)_repeat(2,minmax(0,1fr))_12rem]";

// Routing comes from server servedTiers; the page must not derive privacy routes.
function servingBinding(
	own: readonly ModelAssignment[],
	tier: DataHandlingTier,
): ModelAssignment | undefined {
	return own.find((binding) => binding.servedTiers.includes(tier));
}

export interface ModelAssignmentsPageProps {
	recentUsage?: RecentModelUsage[];
	lastChange?: ConfigAuditEntryView;
	historyFailure?: RefreshFailure;

	workspaceSlug: string;
	state: LoadState;
	bindings: ModelAssignment[];
	availableModels: AvailableLlmModel[];
	practicesEnabled: boolean;
	/**
	 * Whether the instance lets this workspace add its own providers. False, a hint that would send
	 * the admin to add one names who can share a model instead.
	 */
	ownProviderAllowed: boolean;
	/** The workspace's own providers, below the models. A picker with nothing to offer links to it. */
	providerPanel?: ReactElement;
	usage?: WorkspaceLlmUsageReport;
	focusPurpose?: ModelPurpose;
	refreshFailure?: RefreshFailure;
	onFocusPurposeClosed?: () => void;
	/** Rows with a save or clear in flight, keyed by {@link bindingTargetKey}. */
	pendingWrites: ReadonlyMap<string, BindingWrite>;
	/** Bumped after a write lands so the row reseeds from what the server returned. */
	saveRevisions?: Partial<Record<string, number>>;
	/** The server's refusal of the last save, worded by the route, shown in the row it refused. */
	saveErrors?: Partial<Record<string, string>>;
	onSave: (target: BindingTarget, body: ModelAssignmentRequest) => void;
	onTurnOff: (target: BindingTarget) => void;
}

export function ModelAssignmentsPage({
	workspaceSlug,
	recentUsage,
	lastChange,
	historyFailure,
	state,
	usage,
	providerPanel,
	refreshFailure,
	...ready
}: ModelAssignmentsPageProps) {
	const ownProvider = usage === undefined ? undefined : purseCap(usage, "OWN_PROVIDER");
	const failure = state.status === "error" ? state : refreshFailure;
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["workspace-ai-models"]}
				description={
					<>
						<DocLink doc="membersAiChoices">
							How a member’s AI choice limits which model serves them
						</DocLink>
						.
					</>
				}
			/>

			<div className="space-y-8">
				{usage !== undefined && (ownProvider?.paused === true || usage.instancePaused) && (
					<div className="space-y-3">
						{ownProvider?.paused === true && (
							<BudgetExhaustedAlert
								scope="own"
								verdict={ownProvider.verdict}
								context="models"
								workspaceSlug={workspaceSlug}
							/>
						)}
						{usage.instancePaused && (
							<BudgetExhaustedAlert
								scope="shared"
								verdict={usage.instanceBudgetVerdict}
								context="models"
								workspaceSlug={workspaceSlug}
							/>
						)}
					</div>
				)}

				{failure !== undefined && (
					<QueryErrorAlert
						error={failure.error}
						title={
							state.status === "error"
								? "We could not load AI models"
								: "We could not refresh AI models"
						}
						pending={failure.pending}
						onRetry={failure.onRetry}
					/>
				)}
				{state.status === "loading" && <PurposeGroupsSkeleton />}
				{state.status === "ready" && (
					<>
						<PurposeGroups recentUsage={recentUsage} workspaceSlug={workspaceSlug} {...ready} />
						{lastChange?.id != null && (
							<p className="flex flex-wrap items-baseline gap-x-1.5 text-sm text-muted-foreground">
								<Link
									to="/w/$workspaceSlug/settings/audit"
									params={{ workspaceSlug }}
									search={{ entry: lastChange.id }}
									className="text-foreground underline-offset-4 hover:underline"
								>
									Last model change
								</Link>
								<span>
									{actorDisplay(lastChange).primary} {changeSummary(lastChange)}
								</span>
								<RelativeTime value={lastChange.occurredAt} />
							</p>
						)}
						{historyFailure && (
							<QueryErrorAlert
								title="We could not load recent model activity"
								{...historyFailure}
							/>
						)}
						{recentUsage && recentUsage.length > 0 && (
							<Section title="Last 7 days">
								<ModelHistory rows={recentUsage} models={ready.availableModels} />
							</Section>
						)}
						{providerPanel}
					</>
				)}
			</div>
		</PageLayout>
	);
}

function ModelHistory({ rows, models }: { rows: RecentModelUsage[]; models: AvailableLlmModel[] }) {
	const now = useNow();
	const history = Array.from(
		groupsOf(rows, (row) => row.scope + row.modelId),
		([key, items]) => {
			const model = models.find((candidate) => candidate.scope + candidate.id === key);
			const activity = modelActivity(items);
			const days = weekBuckets(
				items.map((row) => ({ day: row.day, amount: row.calls })),
				now,
			);
			return {
				key,
				model,
				activity,
				days,
				name: model?.displayName ?? items.at(-1)?.model ?? "Removed model",
			};
		},
	).sort((a, b) => b.activity.calls - a.activity.calls);
	return (
		<ul aria-label="Model calls in the last 7 days" className="divide-y border-y">
			{history.map(({ key, name, activity, model, days }) => (
				<li
					key={key}
					className="grid items-center gap-3 py-4 text-sm md:grid-cols-[minmax(0,1.3fr)_10rem_minmax(0,1.7fr)] md:gap-6"
				>
					<div className="min-w-0">
						<h3 className="font-medium wrap-anywhere">{name}</h3>
						{model && <p className="text-muted-foreground">{model.connectionDisplayName}</p>}
						<dl className="mt-1 flex flex-wrap gap-x-3 text-xs text-muted-foreground">
							{activity.purposes.map(({ name: purpose, count }) => (
								<div key={purpose} className="flex gap-1">
									<dt>{purpose}</dt>
									<dd className="tabular-nums">{formatNumber(count)}</dd>
								</div>
							))}
						</dl>
					</div>
					<BucketBars
						name={`${name} calls`}
						bucket="DAY"
						span={undefined}
						rows={days}
						inspectable
						showAxis={false}
						fill="var(--color-muted-foreground)"
					/>
					<dl className="grid grid-cols-2 gap-3 tabular-nums sm:grid-cols-4 md:text-right">
						{[
							["Calls", formatNumber(activity.calls)],
							["Failed calls", formatNumber(activity.failures)],
							["Avg per call", activity.time],
							["AI spend", activity.spend],
						].map(([label, value]) => (
							<div key={label}>
								<dt className="text-xs text-muted-foreground">{label}</dt>
								<dd className="font-medium">{value}</dd>
							</div>
						))}
					</dl>
				</li>
			))}
		</ul>
	);
}

function TierHeader() {
	return (
		<div
			aria-hidden="true"
			className="hidden items-center gap-3 border-b px-4 py-2 text-xs text-muted-foreground md:flex"
		>
			<div className={cn("grid flex-1 items-center gap-x-4", ROW_GRID)}>
				<span />
				{TIER_COLUMNS.map(({ label, icon: Icon }) => (
					<span key={label} className="flex items-center gap-1.5">
						<Icon className="size-3.5 shrink-0" />
						{label}
					</span>
				))}
				<span />
			</div>
			{/* Holds the width of the rows' chevron, so the columns line up with them. */}
			<span className="size-4 shrink-0" />
		</div>
	);
}

function PurposeGroupsSkeleton() {
	return (
		<div aria-busy="true">
			<Section title={REVIEWS_GROUP.title} description={REVIEWS_GROUP.rule}>
				<Card flush>
					<TierHeader />
					<div className="divide-y">
						{REVIEWS_GROUP.purposes.map((purpose) => (
							<div key={purpose} className="flex items-center gap-3 px-4 py-3">
								<div
									className={cn("grid flex-1 grid-cols-1 items-center gap-x-4 gap-y-2", ROW_GRID)}
								>
									<div className="flex items-center gap-3">
										<Skeleton className="size-8 shrink-0 rounded-md" />
										<Skeleton className="h-4 w-32" />
									</div>
									{TIER_COLUMNS.map((column) => (
										<Skeleton key={column.label} className="h-4 w-full max-w-28" />
									))}
								</div>
								<Skeleton className="size-4 shrink-0" />
							</div>
						))}
					</div>
				</Card>
			</Section>
		</div>
	);
}

interface TierCell {
	column: TierColumn;
	binding?: ModelAssignment;
	model?: AvailableLlmModel;
}

interface PurposeView {
	purpose: ModelPurpose;
	bindings: ModelAssignment[];
	off: boolean;
	status: PurposeStatus | null;
	cells: TierCell[];
}

interface PurposeViewInput {
	bindings: ModelAssignment[];
	availableModels: AvailableLlmModel[];
	practicesEnabled: boolean;
}

function purposeView(
	purpose: ModelPurpose,
	{ bindings, availableModels, practicesEnabled }: PurposeViewInput,
): PurposeView {
	const own = bindings.filter((binding) => binding.purpose === purpose);
	const off = purpose !== "CONVERSATION" && !practicesEnabled;
	// With reviews off, list every saved tier. Not declared is never a member's choice.
	const columns: readonly TierColumn[] = off
		? [
				...TIER_COLUMNS,
				{
					tier: "UNDECLARED",
					label: DATA_HANDLING_DEFS.UNDECLARED.label,
					icon: DATA_HANDLING_DEFS.UNDECLARED.icon,
				},
			]
		: TIER_COLUMNS;
	const cells = columns.map((column) => {
		const binding = off
			? own.find((candidate) => candidate.dataHandlingTier === column.tier)
			: servingBinding(own, column.tier);
		return { column, binding, model: modelOf(binding, availableModels) };
	});
	return {
		purpose,
		bindings: own,
		off,
		cells,
		status: purposeStatus({
			bindings: own,
			served: cells.map((cell) => cell.binding !== undefined),
			off,
		}),
	};
}

function opensAtMount(view: PurposeView): boolean {
	return (
		view.status === "NEEDS_ATTENTION" ||
		(view.purpose === "PRACTICE_REVIEW" && view.status === "NOT_SET")
	);
}

type PurposeGroupsProps = { workspaceSlug: string } & Omit<
	ModelAssignmentsPageProps,
	"workspaceSlug" | "state" | "usage" | "providerPanel" | "refreshFailure"
>;

function PurposeGroups({
	workspaceSlug,
	focusPurpose,
	onFocusPurposeClosed,
	...props
}: PurposeGroupsProps) {
	const views = new Map(
		REVIEWS_GROUP.purposes.map((purpose) => [purpose, purposeView(purpose, props)]),
	);
	// Decide initial expansion once so saving does not move the admin's place.
	const [open, setOpen] = useState<ModelPurpose[]>(() =>
		REVIEWS_GROUP.purposes.filter((purpose) => {
			const view = views.get(purpose);
			return view !== undefined && opensAtMount(view);
		}),
	);
	const openValue =
		focusPurpose === undefined || open.includes(focusPurpose) ? open : [...open, focusPurpose];
	const onOpenChange = (next: ModelPurpose[]) => {
		setOpen(next);
		if (focusPurpose !== undefined && !next.includes(focusPurpose)) {
			onFocusPurposeClosed?.();
		}
	};
	const reviewsOffLink = (
		<Link
			to="/w/$workspaceSlug/admin/practices/review"
			params={{ workspaceSlug }}
			search={{ section: "automated-review" }}
			className="underline underline-offset-4"
		>
			Open review settings
		</Link>
	);
	const off = !props.practicesEnabled;

	return (
		<PurposeGroupSection
			group={REVIEWS_GROUP}
			description={
				<>
					{REVIEWS_GROUP.rule}
					{off && <> Practice reviews are off, so their model is not used. {reviewsOffLink}</>}
				</>
			}
			views={views}
			openValue={openValue}
			onOpenChange={onOpenChange}
			focusPurpose={focusPurpose}
			rowProps={props}
		/>
	);
}

type RowProps = Omit<PurposeGroupsProps, "workspaceSlug" | "focusPurpose" | "onFocusPurposeClosed">;

interface PurposeGroupSectionProps {
	group: PurposeGroup;
	description: ReactNode;
	views: ReadonlyMap<ModelPurpose, PurposeView>;
	openValue: ModelPurpose[];
	onOpenChange: (next: ModelPurpose[]) => void;
	focusPurpose?: ModelPurpose;
	refreshFailure?: RefreshFailure;
	rowProps: RowProps;
}

function scrollToRow(node: HTMLElement | null) {
	node?.scrollIntoView({ block: "start" });
}

function PurposeGroupSection({
	group,
	description,
	views,
	openValue,
	onOpenChange,
	focusPurpose,
	rowProps,
}: PurposeGroupSectionProps) {
	return (
		<Section title={group.title} description={description}>
			<Card flush className="overflow-hidden">
				<TierHeader />
				<Accordion
					multiple
					value={openValue}
					onValueChange={(next) => onOpenChange(next.filter(isModelPurpose))}
				>
					{group.purposes.map((purpose) => {
						const view = views.get(purpose);
						return (
							view && (
								<PurposeRow
									key={purpose}
									view={view}
									linked={purpose === focusPurpose}
									rowRef={purpose === focusPurpose ? scrollToRow : undefined}
									{...rowProps}
								/>
							)
						);
					})}
				</Accordion>
			</Card>
		</Section>
	);
}

// Screen readers need the tier label because table headers may not be read with cells.
function TierCellView({ cell, off }: { cell: TierCell; off: boolean }) {
	const { column, binding, model } = cell;
	const ColumnIcon = column.icon;
	// A fallback, or the one review model: the cell says so when its tier is not the column's.
	const otherTier = binding !== undefined && binding.dataHandlingTier !== column.tier;
	return (
		<span
			className={cn(
				"flex min-w-0 items-center gap-2 text-sm font-normal",
				off && binding !== undefined && "text-muted-foreground",
			)}
		>
			{/* Below `md` the header is gone, so each cell names its column with the icon. */}
			<ColumnIcon className="size-3.5 shrink-0 text-muted-foreground md:hidden" aria-hidden />
			<span
				className={
					column.tier === "UNDECLARED"
						? "shrink-0"
						: "shrink-0 whitespace-nowrap text-muted-foreground md:sr-only"
				}
			>
				{column.label}:{" "}
			</span>
			{binding !== undefined && (
				<>
					<CellModel model={model} />
					{off && <span className="sr-only"> (not used while practice reviews are off)</span>}
					{otherTier && (
						<span className="shrink-0 text-xs whitespace-nowrap text-muted-foreground">
							{
								definitionFor(
									DATA_HANDLING_DEFS,
									binding.dataHandlingTier,
									UNKNOWN_DATA_HANDLING_DEF,
								).label
							}
						</span>
					)}
				</>
			)}
			{binding === undefined && (
				<>
					<span aria-hidden className="text-muted-foreground">
						—
					</span>
					<span className="sr-only">none</span>
				</>
			)}
		</span>
	);
}

function CellModel({ model }: { model: AvailableLlmModel | undefined }) {
	const name = model?.displayName ?? "A model no longer offered here";
	return (
		<>
			<AiMark brand={model?.brand} size="sm" />
			<span className="min-w-0 wrap-anywhere whitespace-normal" title={name}>
				{name}
			</span>
		</>
	);
}

interface PurposeRowProps extends RowProps {
	view: PurposeView;
	linked: boolean;
	rowRef?: (node: HTMLElement | null) => void;
}

function PurposeRow({
	recentUsage,
	view,
	linked,
	rowRef,
	availableModels,
	ownProviderAllowed,
	pendingWrites,
	saveRevisions,
	saveErrors,
	onSave,
	onTurnOff,
}: PurposeRowProps) {
	const titleId = useId();
	const { purpose, bindings, off, status, cells } = view;
	const { title, description } = definitionFor(
		MODEL_PURPOSE_DEFS,
		purpose,
		UNKNOWN_MODEL_PURPOSE_DEF,
	);
	return (
		<AccordionItem value={purpose} ref={rowRef} className="relative scroll-mt-24">
			{linked && <span aria-hidden className="absolute inset-y-0 left-0 w-0.5 bg-brand" />}
			<AccordionTrigger
				headingLevel={3}
				className="items-center gap-3 px-4 py-3 hover:no-underline"
			>
				<span
					className={cn("grid min-w-0 flex-1 grid-cols-1 items-center gap-x-4 gap-y-2", ROW_GRID)}
				>
					<span className="flex min-w-0 items-center gap-3">
						<ModelKindMark purpose={purpose} size="md" label="none" />
						<span id={titleId} className="min-w-0 font-medium">
							{title}
						</span>
					</span>
					{cells.map((cell) => (
						<span
							key={cell.column.label}
							className={cn(
								"min-w-0",
								cell.column.tier === "UNDECLARED" && "md:col-span-2 md:col-start-2 md:row-start-2",
							)}
						>
							<TierCellView cell={cell} off={off} />
						</span>
					))}
					{/* Last below `md` too, so the badge never squeezes the title beside it. */}
					<span className="flex empty:hidden md:col-start-4 md:row-start-1 md:justify-end">
						{status && <StatusBadge def={PURPOSE_STATUS_DEFS[status]} />}
					</span>
				</span>
			</AccordionTrigger>
			{/* Gaps rather than margins: the panel's own paragraph margin would reach every form below. */}
			<AccordionContent
				aria-labelledby={titleId}
				className="flex flex-col gap-6 px-4 pt-2 pb-6 [&_p:not(:last-child)]:mb-0"
			>
				<p className="max-w-2xl text-muted-foreground">{description}</p>
				<div className="divide-y border-t">
					{DATA_HANDLING_TIERS.map((tier) => {
						const target: BindingTarget = { purpose, tier };
						const key = bindingTargetKey(target);
						const binding = bindings.find((candidate) => candidate.dataHandlingTier === tier);
						// No AI choice allows an undeclared model, so it serves no conversation. Keep an unused
						// assignment editable so the admin can clear it.
						if (tier === "UNDECLARED" && purpose === "CONVERSATION" && binding === undefined) {
							return null;
						}
						return (
							<ModelAssignmentEditor
								recentUsage={recentUsage}
								key={`${key}:${saveRevisions?.[key] ?? 0}`}
								target={target}
								binding={binding}
								availableModels={availableModels}
								ownProviderAllowed={ownProviderAllowed}
								practiceReviewsOff={off}
								pendingWrite={pendingWrites.get(key)}
								saveError={saveErrors?.[key]}
								onSave={onSave}
								onTurnOff={onTurnOff}
							/>
						);
					})}
				</div>
			</AccordionContent>
		</AccordionItem>
	);
}
