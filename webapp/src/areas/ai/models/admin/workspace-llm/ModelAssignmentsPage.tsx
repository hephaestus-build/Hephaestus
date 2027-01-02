import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { type ReactElement, type ReactNode, useId, useState } from "react";
import { DocLink } from "@/components/patterns/details/DocLink";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { LoadingRegion } from "@/components/ui/loading-region";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import type {
	ModelAssignment,
	ModelAssignmentRequest,
	AvailableLlmModel,
	WorkspaceLlmUsageReport,
} from "@/api/types.gen";
import { purseCap } from "@/areas/ai/usage/admin/usage-utils";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import type { LoadState } from "@/lib/panel-state";

import { DataHandlingMark } from "@/areas/ai/vocabulary/DataHandlingMark";
import {
	UNKNOWN_MODEL_PURPOSE_DEF,
	MODEL_PURPOSE_DEFS,
	MODEL_PURPOSES,
	type ModelPurpose,
	isModelPurpose,
} from "@/areas/ai/vocabulary/model-purpose-defs";
import { ModelKindMark } from "@/areas/ai/vocabulary/ModelKindMark";
import {
	PURPOSE_STATUS_DEFS,
	type PurposeStatus,
	purposeStatus,
} from "@/areas/ai/vocabulary/purpose-status-defs";
import { AiMark } from "@/components/icons/AiMark";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { MEMBER_AI_CHOICE_DEFS } from "@/domain/accounts/member-ai-choice";
import {
	type DataHandlingTier,
	DATA_HANDLING_DEFS,
	DATA_HANDLING_TIERS,
	UNKNOWN_DATA_HANDLING_DEF,
} from "@/domain/learning/data-handling-defs";

import { BudgetExhaustedAlert } from "@/areas/ai/usage/admin/BudgetExhaustedAlert";
import { OrganizationLimitAlert } from "@/areas/ai/usage/admin/OrganizationLimitAlert";
import { ModelAssignmentEditor, modelOf, type TierAssignment } from "./ModelAssignmentEditor";

export interface BindingTarget {
	purpose: ModelPurpose;
	tier: DataHandlingTier;
}

export function bindingTargetKey({ purpose, tier }: BindingTarget): string {
	return `${purpose}:${tier}`;
}

export type BindingWrite = "SAVE" | "CLEAR";

interface PurposeGroup {
	title: string;
	rule: string;
	purposes: ModelPurpose[];
}

const REVIEWS_GROUP: PurposeGroup = {
	title: "Reviews and conversations",
	rule: "A practice review uses the first of these models that is ready: In-house, Cloud, Not declared. A conversation uses a model that the member’s AI choice allows. A member who chose No AI gets neither.",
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
						Choose the models that run practice reviews and conversations.{" "}
						<DocLink doc="membersAiChoices">
							How a member’s AI choice limits which model serves them
						</DocLink>
						.
					</>
				}
			/>

			<div className="space-y-8">
				{usage?.organizationLimitReached === true && <OrganizationLimitAlert />}
				{usage !== undefined &&
					!usage.organizationLimitReached &&
					(ownProvider?.paused === true || usage.instancePaused) && (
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
						{/* The unsaved changes belong to one workspace. */}
						<PurposeGroups key={workspaceSlug} workspaceSlug={workspaceSlug} {...ready} />
						{providerPanel}
					</>
				)}
			</div>
		</PageLayout>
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
		<div>
			<Section title={REVIEWS_GROUP.title} description={REVIEWS_GROUP.rule}>
				<Card flush>
					<TierHeader />
					<LoadingRegion label="Loading model assignments…">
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
					</LoadingRegion>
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

/** A fallback, or the one review model: its tier is not the column's, and the page says so. */
function servedByAnotherTier({ column, binding }: TierCell): boolean {
	return binding !== undefined && binding.dataHandlingTier !== column.tier;
}

/** The opened row says which model the closed row shows for a tier that has none of its own in use. */
function ServingNote({
	cell: { column, model },
	from,
}: {
	cell: TierCell;
	from: DataHandlingTier;
}) {
	return (
		<>
			Members who chose {column.label} now get{" "}
			<span className="font-medium text-foreground">
				{model?.displayName ?? "a model no longer offered here"}
			</span>{" "}
			from the {definitionFor(DATA_HANDLING_DEFS, from, UNKNOWN_DATA_HANDLING_DEF).label}{" "}
			assignment.
		</>
	);
}

// Screen readers need the tier label because table headers may not be read with cells.
function TierCellView({ cell, off }: { cell: TierCell; off: boolean }) {
	const { column, binding, model } = cell;
	const ColumnIcon = column.icon;
	const otherTier = servedByAnotherTier(cell);
	return (
		<span
			className={cn(
				"flex min-w-0 items-center gap-2 text-sm font-normal",
				off && binding !== undefined && "text-muted-foreground",
			)}
		>
			{/* Below `md` the header is gone, so each cell names its column with the icon. */}
			<ColumnIcon className="size-3.5 shrink-0 text-muted-foreground md:hidden" aria-hidden />
			<span className={column.tier === "UNDECLARED" ? "shrink-0" : "sr-only"}>
				{column.label}:{" "}
			</span>
			{binding !== undefined && (
				<>
					<CellModel model={model} />
					{off && <span className="sr-only"> (not used while practice reviews are off)</span>}
					{otherTier && (
						<DataHandlingMark
							tier={binding.dataHandlingTier}
							label="visible"
							className="shrink-0"
						/>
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
			<span className="min-w-0 truncate" title={name}>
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
	const tiers = DATA_HANDLING_TIERS.flatMap((tier): TierAssignment[] => {
		const key = bindingTargetKey({ purpose, tier });
		const binding = bindings.find((candidate) => candidate.dataHandlingTier === tier);
		// No AI choice allows an undeclared model, so it serves no conversation. Keep an unused
		// assignment editable so the admin can clear it.
		if (tier === "UNDECLARED" && purpose === "CONVERSATION" && binding === undefined) {
			return [];
		}
		const cell = cells.find((candidate) => candidate.column.tier === tier);
		const from = cell && servedByAnotherTier(cell) ? cell.binding?.dataHandlingTier : undefined;
		return [
			{
				tier,
				binding,
				revision: saveRevisions?.[key] ?? 0,
				pendingWrite: pendingWrites.get(key),
				saveError: saveErrors?.[key],
				serving: cell && from ? <ServingNote cell={cell} from={from} /> : undefined,
			},
		];
	});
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
				<ModelAssignmentEditor
					purpose={purpose}
					tiers={tiers}
					availableModels={availableModels}
					ownProviderAllowed={ownProviderAllowed}
					practiceReviewsOff={off}
					onSave={onSave}
					onTurnOff={onTurnOff}
				/>
			</AccordionContent>
		</AccordionItem>
	);
}
