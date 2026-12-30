import { format, subDays } from "date-fns";
import { AlertCircle, History } from "lucide-react";
import { type ReactNode, useState } from "react";
import type { CreateReviewBatchRequest, ReviewBatch, WorkOption } from "@/api/types.gen";
import {
	REVIEW_BATCH_STATUS_DEFS,
	reviewBatchSkipSummary,
} from "@/areas/practices/vocabulary/review-batch-status-defs";
import { WorkTypeSelect } from "@/areas/practices/vocabulary/WorkTypeSelect";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Progress } from "@/components/ui/progress";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate } from "@/lib/dates";
import { itemKindLabel, itemKindNoun } from "@/lib/item-kinds";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";
import type { LoadState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { useWorkOptions } from "@/lib/work-options";
import { reviewTargets } from "./review/review-targets";

export type ReviewBatchStatusChange = "RUNNING" | "PAUSED" | "CANCELLED";

export interface WorkspacePracticeReviewBatchProps {
	batches: ReviewBatch[];
	/** How many reviews of past work this workspace has: `batches` is the page that shows them. */
	totalBatches: number;
	load: LoadState;
	pending?: "estimate" | ReviewBatchStatusChange;
	onEstimate: (request: CreateReviewBatchRequest) => void;
	onChangeStatus: (batch: ReviewBatch, status: ReviewBatchStatusChange) => void;
}

const WINDOWS = [
	{ value: "7", label: "The last 7 days" },
	{ value: "30", label: "The last 30 days" },
	{ value: "90", label: "The last 90 days" },
	{ value: "180", label: "The last 180 days" },
] as const;

const PAUSE_EXPLANATIONS: Record<NonNullable<ReviewBatch["pauseReason"]>, string> = {
	PAUSED_BY_ADMIN:
		"A workspace admin paused this review. Resume it to continue from where it stopped.",
	BUDGET_EXHAUSTED:
		"The monthly AI budget funding these reviews is used up or not chosen yet. Nothing has been skipped. The review continues from where it stopped once the budget resets, the cap is raised, or an admin chooses the budget.",
	REVIEW_MODEL_UNBOUND:
		"This workspace has no review model that can run. Nothing has been skipped. The review continues once one is chosen under AI models.",
	WORKSPACE_UNAVAILABLE:
		"Practice reviews are off for this workspace, or the workspace is not active. Nothing has been skipped. The review continues once they are back on.",
};

const countOf = (count: number, itemKind: string, options: readonly WorkOption[]) =>
	`${formatNumber(count)} ${itemKindNoun(itemKind, count, options)}`;

const formatWindow = (batch: ReviewBatch) => {
	const from = asDate(batch.from);
	const to = asDate(batch.to);
	if (!from || !to) {
		return "Dates unavailable";
	}
	return `${format(from, "d MMM yyyy")} – ${format(to, "d MMM yyyy")}`;
};

// Missing estimates are unknown; a measured zero remains a valid estimate.
const formatEstimate = (value: string | null) =>
	value === null ? undefined : formatCostUsd(Number(value));

// Require estimate confirmation before a review can consume the workspace's AI budget.
export function WorkspacePracticeReviewBatch({
	batches,
	totalBatches,
	load,
	pending,
	onEstimate,
	onChangeStatus,
}: WorkspacePracticeReviewBatchProps) {
	const pastWork = batches.filter((batch) => batch.origin === "BACKFILL");
	const awaiting = pastWork.find((batch) => batch.status === "AWAITING_CONFIRMATION");
	const active = pastWork.find((batch) => batch.status === "RUNNING" || batch.status === "PAUSED");
	const history = pastWork.filter(
		(batch) => batch.status === "COMPLETED" || batch.status === "CANCELLED",
	);
	// A first read that failed says nothing about past reviews or a running one: the error stands in
	// for the history, and a new estimate waits for the page to know that nothing is running.
	const loading = load.status === "loading";
	const unknown = load.status === "error" && batches.length === 0;

	let current: ReactNode;
	if (active) {
		current = (
			<ActiveBatchSection batch={active} pending={pending} onChangeStatus={onChangeStatus} />
		);
	} else if (awaiting) {
		current = (
			<ConfirmationSection batch={awaiting} pending={pending} onChangeStatus={onChangeStatus} />
		);
	} else {
		current = (
			<EstimateSection
				disabled={loading || unknown || pending !== undefined}
				pending={pending === "estimate"}
				onEstimate={onEstimate}
			/>
		);
	}

	return (
		<div className="space-y-8">
			{load.status === "error" ? (
				<Alert variant="destructive">
					<AlertCircle />
					<AlertTitle>We could not load reviews of past work</AlertTitle>
					<AlertDescription>
						<p>A running review is not affected. Check your connection, then try again.</p>
						<Button variant="outline" size="sm" pending={load.pending} onClick={load.onRetry}>
							Retry
						</Button>
					</AlertDescription>
				</Alert>
			) : null}

			{current}

			{!unknown && (
				<HistorySection
					batches={history}
					loading={loading}
					olderOnes={Math.max(0, totalBatches - batches.length)}
				/>
			)}
		</div>
	);
}

function EstimateSection({
	disabled,
	pending,
	onEstimate,
}: {
	disabled: boolean;
	pending: boolean;
	onEstimate: (request: CreateReviewBatchRequest) => void;
}) {
	const options = useWorkOptions();
	const kinds = reviewTargets(options, "past");
	const [selected, setSelected] = useState<string>();
	const itemKind = kinds.find((kind) => kind.value === selected)?.value ?? kinds[0]?.value;
	const [days, setDays] = useState("30");

	if (itemKind === undefined) {
		return (
			<EmptyState
				variant="plain"
				icon={<History />}
				title="Reviews of past work are unavailable"
				description="You can review past work only for kinds of work with recorded events."
			/>
		);
	}

	const estimate = () => {
		const to = new Date();
		onEstimate({ itemKind, from: subDays(to, Number(days)), to, budgetUsd: null });
	};

	return (
		<section className="space-y-4" aria-labelledby="batch-estimate-heading">
			<div className="space-y-1">
				<h2 id="batch-estimate-heading" className="text-lg font-semibold">
					Review past work
				</h2>
				<p className="text-sm text-muted-foreground">
					Reviews normally start when work happens, so anything from before this workspace was set
					up has never been reviewed. This reviews it once, as it stands today.
				</p>
			</div>
			<FieldGroup>
				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel id="batch-kind-label">Kind of work</FieldLabel>
						<FieldDescription>
							One kind at a time, so the estimate means one thing.
						</FieldDescription>
					</FieldContent>
					<WorkTypeSelect
						items={kinds}
						value={itemKind}
						onChange={setSelected}
						id="batch-kind"
						className="w-full @md/field-group:w-56"
						aria-labelledby="batch-kind-label"
					/>
				</Field>
			</FieldGroup>

			<FieldGroup>
				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel id="batch-window-label">How far back</FieldLabel>
						<FieldDescription>Includes work with activity in this period.</FieldDescription>
					</FieldContent>
					<Select items={WINDOWS} value={days} onValueChange={requireSelection(setDays)}>
						<SelectTrigger id="batch-window" className="w-full @md/field-group:w-56">
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-labelledby="batch-window-label" />
					</Select>
				</Field>
			</FieldGroup>

			<div className="flex items-center gap-3">
				<Button pending={pending} onClick={estimate} disabled={disabled}>
					Estimate this review
				</Button>
				<p className="text-sm text-muted-foreground">Nothing is reviewed until you confirm.</p>
			</div>
		</section>
	);
}

type BatchSectionProps = Pick<WorkspacePracticeReviewBatchProps, "pending" | "onChangeStatus"> & {
	batch: ReviewBatch;
};

function ConfirmationSection({ batch, pending, onChangeStatus }: BatchSectionProps) {
	const options = useWorkOptions();
	const noun = itemKindNoun(batch.itemKind, 1, options);
	const plural = itemKindNoun(batch.itemKind, 2, options);
	const cost = formatEstimate(batch.estimatedCostUsd);
	const nothingToDo = batch.estimatedItems === 0;

	return (
		<section className="space-y-4" aria-labelledby="batch-confirm-heading">
			<div className="space-y-1">
				<h2 id="batch-confirm-heading" className="text-lg font-semibold">
					Confirm this review of past work
				</h2>
				<p className="text-sm text-muted-foreground">{formatWindow(batch)}</p>
			</div>
			<div className="grid gap-4 sm:grid-cols-2">
				<div>
					<p className="text-sm text-muted-foreground">Work to review</p>
					<p className="text-2xl type-display">
						<WorkTypeLabel
							itemKind={batch.itemKind}
							label={countOf(batch.estimatedItems, batch.itemKind, options)}
						/>
					</p>
				</div>
				<div>
					<p className="text-sm text-muted-foreground">Estimated AI spend</p>
					<p className="text-2xl type-display">{cost ?? "Unknown"}</p>
					{hasText(cost) ? null : (
						<p className="text-sm text-muted-foreground">
							This workspace has no priced reviews yet, so there is nothing to base an estimate on.
						</p>
					)}
				</div>
			</div>

			<Alert>
				<AlertCircle />
				<AlertTitle>What a review of past work does and does not do</AlertTitle>
				<AlertDescription>
					Each {noun} is reviewed once, as it stands now. There is no record of how it looked while
					it was being worked on. Nothing is posted on the work itself and nobody is notified.
					Commenting on {plural} that are already finished would notify everyone involved about work
					nobody can act on. The observations it records are kept separate from your live trends,
					because older work has been polished since. A comparison of the two would invent an
					improvement nobody made.
				</AlertDescription>
			</Alert>

			<div className="flex flex-wrap items-center gap-3">
				<Button
					pending={pending === "RUNNING"}
					onClick={() => onChangeStatus(batch, "RUNNING")}
					disabled={pending !== undefined || nothingToDo}
				>
					{nothingToDo
						? "Nothing to review"
						: `Review ${countOf(batch.estimatedItems, batch.itemKind, options)}`}
				</Button>
				<Button
					variant="outline"
					onClick={() => onChangeStatus(batch, "CANCELLED")}
					pending={pending === "CANCELLED"}
					disabled={pending !== undefined}
				>
					Discard estimate
				</Button>
				{nothingToDo ? (
					<p className="text-sm text-muted-foreground">
						No work matched that period. Discard this estimate and try a longer one.
					</p>
				) : null}
			</div>
		</section>
	);
}

function ActiveBatchSection({ batch, pending, onChangeStatus }: BatchSectionProps) {
	const options = useWorkOptions();
	const paused = batch.status === "PAUSED";
	const nextStatus = paused ? "RUNNING" : "PAUSED";
	const walked = batch.submittedCount + batch.skippedCount + batch.failedCount;
	const total = Math.max(batch.estimatedItems, walked);
	const percent = total === 0 ? 100 : Math.round((walked / total) * 100);

	return (
		<section className="space-y-4" aria-labelledby="batch-active-heading">
			<div className="space-y-1">
				<div className="flex items-center gap-2">
					<h2 id="batch-active-heading" className="text-lg font-semibold">
						Reviewing past work
					</h2>
					<StatusBadge def={definitionFor(REVIEW_BATCH_STATUS_DEFS, batch.status)} />
				</div>
				<p className="text-sm text-muted-foreground">{formatWindow(batch)}</p>
			</div>
			<div className="space-y-2">
				<Progress value={percent} aria-label="Progress of the review of past work" />
				<p className="text-sm text-muted-foreground">
					{formatNumber(walked)} of{" "}
					<WorkTypeLabel
						itemKind={batch.itemKind}
						label={countOf(total, batch.itemKind, options)}
					/>{" "}
					looked at. {formatNumber(batch.submittedCount)} sent for review.
					{batch.failedCount > 0
						? ` ${batch.failedCount} could not be read, so were not reviewed.`
						: ""}
				</p>
				{batch.skippedCount > 0 && (
					<p className="text-sm text-muted-foreground">{reviewBatchSkipSummary(batch)}</p>
				)}
			</div>

			<AlertRegion>
				{paused && batch.pauseReason !== null && (
					<Alert>
						<AlertCircle />
						<AlertTitle>Paused, not skipping</AlertTitle>
						<AlertDescription>{PAUSE_EXPLANATIONS[batch.pauseReason]}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>

			<div className="flex flex-wrap items-center gap-3">
				<Button
					pending={pending === nextStatus}
					disabled={pending !== undefined}
					variant="outline"
					onClick={() => onChangeStatus(batch, nextStatus)}
				>
					{paused ? "Resume" : "Pause"}
				</Button>
				<Button
					variant="ghost"
					onClick={() => onChangeStatus(batch, "CANCELLED")}
					pending={pending === "CANCELLED"}
					disabled={pending !== undefined}
				>
					Stop this review
				</Button>
			</div>
		</section>
	);
}

function HistorySection({
	batches,
	loading,
	olderOnes,
}: {
	batches: ReviewBatch[];
	loading: boolean;
	olderOnes: number;
}) {
	const options = useWorkOptions();
	let history: ReactNode;
	if (loading) {
		history = (
			<div className="space-y-2" aria-hidden>
				<Skeleton className="h-16 w-full" />
				<Skeleton className="h-16 w-full" />
			</div>
		);
	} else if (batches.length === 0) {
		history = (
			<EmptyState
				variant="plain"
				icon={<History />}
				title="No past work reviewed yet"
				description="Finished and stopped reviews of past work appear here."
			/>
		);
	} else {
		history = (
			<div className="space-y-2">
				{batches.map((batch) => (
					<Item key={batch.id} variant="outline">
						<ItemContent>
							<ItemTitle>
								<WorkTypeLabel
									itemKind={batch.itemKind}
									label={itemKindLabel(batch.itemKind, 2, options)}
								/>
								{": "}
								{formatWindow(batch)}
							</ItemTitle>
							<ItemDescription>
								{batch.status === "CANCELLED"
									? `Stopped after reviewing ${countOf(batch.submittedCount, batch.itemKind, options)}.`
									: `Reviewed ${countOf(batch.submittedCount, batch.itemKind, options)}.`}
								{batch.failedCount > 0
									? ` ${batch.failedCount} could not be read, so were not reviewed.`
									: ""}
							</ItemDescription>
							{batch.skippedCount > 0 && (
								<ItemDescription>{reviewBatchSkipSummary(batch)}</ItemDescription>
							)}
						</ItemContent>
						<ItemActions>
							<StatusBadge def={definitionFor(REVIEW_BATCH_STATUS_DEFS, batch.status)} />
						</ItemActions>
					</Item>
				))}
			</div>
		);
	}

	return (
		<section className="space-y-4" aria-labelledby="batch-history-heading">
			<div className="space-y-1">
				<h2 id="batch-history-heading" className="text-lg font-semibold">
					Earlier reviews of past work
				</h2>
				<p className="text-sm text-muted-foreground">What earlier reviews of past work covered.</p>
			</div>
			{history}
			{olderOnes > 0 && (
				<p className="text-sm text-muted-foreground">
					This shows the newest ones. {olderOnes} older{" "}
					{olderOnes === 1 ? "review is" : "reviews are"} not listed.
				</p>
			)}
		</section>
	);
}
