import { Link } from "@tanstack/react-router";
import { format } from "date-fns";
import { AlertCircle, CalendarClock } from "lucide-react";
import { type ReactNode, useId, useState } from "react";
import type { ReviewBatch, ReviewSchedule, ReviewScheduleInput } from "@/api/types.gen";
import {
	REVIEW_BATCH_STATUS_DEFS,
	reviewBatchSkipSummary,
} from "@/areas/practices/vocabulary/review-batch-status-defs";
import { WorkTypeSelect } from "@/areas/practices/vocabulary/WorkTypeSelect";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { asDate } from "@/lib/dates";
import { ITEM_KIND, itemKindLabel, itemKindNoun } from "@/lib/item-kinds";
import { formatCapUsd } from "@/lib/money";
import { combinePanelStates, type LoadState } from "@/lib/panel-state";
import { reviewBudgetError } from "@/lib/review-budget";
import { hasText } from "@/lib/text";
import { useWorkOptions } from "@/lib/work-options";
import { reviewTargets } from "./review/review-targets";

export interface WorkspacePracticeReviewScheduleProps {
	/** Where its repository reviews are listed. */
	workspaceSlug: string;
	schedules: ReviewSchedule[];
	recentBatches: ReviewBatch[];
	scheduleLoad: LoadState;
	runLoad: LoadState;
	pending?: "create" | { scheduleId: string; action: "replace" | "toggle" | "delete" };
	onCreate: (input: ReviewScheduleInput) => void;
	onReplace: (schedule: ReviewSchedule, input: ReviewScheduleInput) => void;
	onSetEnabled: (schedule: ReviewSchedule, enabled: boolean) => void;
	onDelete: (schedule: ReviewSchedule) => void;
}

const reviewsRepositories = (itemKind: string) => itemKind === ITEM_KIND.repository;

type Cadence = ReviewScheduleInput["cadence"];

const CADENCES: { value: Cadence; label: string }[] = [
	{ value: "DAILY", label: "Every day" },
	{ value: "WEEKLY", label: "Every week" },
];

const LOOKBACK_CEILING: Record<Cadence, number> = { DAILY: 2, WEEKLY: 7 };

const lookbackItems = (cadence: Cadence) =>
	Array.from({ length: LOOKBACK_CEILING[cadence] }, (_, index) => {
		const days = index + 1;
		return { value: String(days), label: days === 1 ? "The last day" : `The last ${days} days` };
	});

const describeSchedule = (schedule: ReviewSchedule, one: string, many: string) => {
	const every = schedule.cadence === "DAILY" ? "Every day" : "Every week";
	if (reviewsRepositories(schedule.itemKind)) {
		const budget =
			schedule.budgetUsd === null ? "no budget" : formatCapUsd(Number(schedule.budgetUsd));
		return `${every}, reviewing each ${one} in the review scope, up to ${budget} for all ${many}`;
	}
	const window =
		schedule.lookbackDays === 1 ? "the last day" : `the last ${schedule.lookbackDays ?? 0} days`;
	return `${every}, covering ${window}`;
};

const formatMoment = (value: Date | null) => {
	const date = asDate(value);
	return date ? format(date, "d MMM yyyy, HH:mm") : undefined;
};

export function WorkspacePracticeReviewSchedule({
	workspaceSlug,
	schedules,
	recentBatches,
	scheduleLoad,
	runLoad,
	pending,
	onCreate,
	onReplace,
	onSetEnabled,
	onDelete,
}: WorkspacePracticeReviewScheduleProps) {
	const options = useWorkOptions();
	const targets = reviewTargets(options, "schedule");
	const scheduledKinds = new Set(schedules.map((schedule) => schedule.itemKind));
	const hasScans =
		scheduledKinds.has(ITEM_KIND.repository) ||
		targets.some(({ value }) => reviewsRepositories(value));
	const repository = itemKindNoun(ITEM_KIND.repository, 1, options);
	const availableKinds = targets.filter((kind) => !scheduledKinds.has(kind.value));
	// A first read that failed leaves no list to show: the error stands in for it, and "nothing is
	// scheduled" would be a claim the page cannot make.
	const reads = combinePanelStates([scheduleLoad, runLoad]);
	const loading = scheduleLoad.status === "loading";
	const unknown = scheduleLoad.status === "error" && schedules.length === 0;

	let scheduleList: ReactNode;
	if (unknown) {
		scheduleList = null;
	} else if (loading) {
		scheduleList = (
			<div className="space-y-2" aria-hidden>
				<Skeleton className="h-16 w-full" />
				<Skeleton className="h-16 w-full" />
			</div>
		);
	} else if (schedules.length === 0) {
		scheduleList = (
			<EmptyState
				variant="plain"
				icon={<CalendarClock />}
				title="Nothing is checked on a schedule"
				description={
					targets.length === 0
						? "None of the available kinds of work support recurring checks."
						: "Add a check below to catch up on work that Hephaestus missed."
				}
			/>
		);
	} else {
		scheduleList = (
			<div className="space-y-2">
				{schedules.map((schedule) => (
					<ScheduleRow
						key={schedule.id}
						schedule={schedule}
						recentBatch={recentBatches.find((batch) => batch.scheduleId === schedule.id)}
						pending={pending}
						onReplace={onReplace}
						onSetEnabled={onSetEnabled}
						onDelete={onDelete}
					/>
				))}
			</div>
		);
	}

	return (
		<section className="space-y-4" aria-labelledby="schedule-heading">
			<div className="space-y-1">
				<h2 id="schedule-heading" className="text-lg font-semibold">
					Keep checking new work
				</h2>
				<p className="text-sm text-muted-foreground">
					Reviews normally start the moment work happens. When a notification is lost, nothing ever
					arrives, and nothing records the review that did not happen. A recurring check looks again
					over the last few days, so anything missed still gets reviewed.
					{hasScans &&
						` A repository schedule reviews each ${repository} instead. A repository review never sends feedback to developers.`}
				</p>
				<p className="text-sm">
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews"
								params={{ workspaceSlug }}
								search={{ kind: "SCAN" }}
							/>
						}
					>
						View repository reviews
					</InlineLink>
				</p>
			</div>
			{reads.status === "error" ? (
				<Alert variant="destructive">
					<AlertCircle />
					<AlertTitle>
						{scheduleLoad.status === "error"
							? "We could not load recurring checks"
							: "We could not load recent run statuses"}
					</AlertTitle>
					<AlertDescription>
						<p>
							{scheduleLoad.status === "error"
								? "Scheduled checks keep running. Check your connection, then try again."
								: "You can still change recurring checks. Retry to update their run statuses."}
						</p>
						<Button variant="outline" size="sm" pending={reads.pending} onClick={reads.onRetry}>
							Retry
						</Button>
					</AlertDescription>
				</Alert>
			) : null}

			{scheduleList}

			{availableKinds.length > 0 ? (
				<section className="space-y-4 border-t pt-4" aria-labelledby="schedule-add-heading">
					<h3 id="schedule-add-heading" className="text-sm font-medium">
						Add a recurring check
					</h3>
					<ScheduleForm
						kinds={availableKinds}
						initial={null}
						pending={pending === "create"}
						disabled={loading || unknown || pending !== undefined}
						onSubmit={onCreate}
					/>
				</section>
			) : null}
		</section>
	);
}

function ScheduleRow({
	schedule,
	recentBatch,
	pending,
	onReplace,
	onSetEnabled,
	onDelete,
}: {
	schedule: ReviewSchedule;
	recentBatch: ReviewBatch | undefined;
	pending: WorkspacePracticeReviewScheduleProps["pending"];
	onReplace: WorkspacePracticeReviewScheduleProps["onReplace"];
	onSetEnabled: WorkspacePracticeReviewScheduleProps["onSetEnabled"];
	onDelete: WorkspacePracticeReviewScheduleProps["onDelete"];
}) {
	const busy = pending !== undefined;
	const action =
		typeof pending === "object" && pending.scheduleId === schedule.id ? pending.action : undefined;
	const [editing, setEditing] = useState(false);
	const [deleting, setDeleting] = useState<ReviewSchedule | null>(null);
	const options = useWorkOptions();
	const kind = itemKindLabel(schedule.itemKind, 2, options);
	const kindNoun = itemKindNoun(schedule.itemKind, 2, options);
	const nextRun = formatMoment(schedule.nextRunAt);
	const lastRun = formatMoment(schedule.lastRunAt);

	let nextCheck = "Paused, so nothing is being checked.";
	if (schedule.enabled) {
		nextCheck = hasText(nextRun)
			? `Next check ${nextRun}.`
			: "The first check happens within the hour.";
	}
	const description = [
		`${describeSchedule(schedule, itemKindNoun(schedule.itemKind, 1, options), kindNoun)}.`,
		nextCheck,
		hasText(lastRun)
			? `Last scheduled attempt ${lastRun}.`
			: "It has not tried a scheduled check yet.",
	].join(" ");

	return (
		<Collapsible
			open={editing}
			onOpenChange={setEditing}
			disabled={busy}
			render={<Item variant="outline" className="flex-wrap" />}
		>
			<ItemContent>
				<ItemTitle>
					<WorkTypeLabel itemKind={schedule.itemKind} label={kind} />
					{recentBatch?.status === "BUDGET_EXHAUSTED" ? (
						<StatusBadge def={REVIEW_BATCH_STATUS_DEFS.BUDGET_EXHAUSTED} />
					) : null}
				</ItemTitle>
				<ItemDescription>{description}</ItemDescription>
				{recentBatch && recentBatch.skippedCount > 0 && (
					<ItemDescription>{reviewBatchSkipSummary(recentBatch)}</ItemDescription>
				)}
				{recentBatch?.status === "BUDGET_EXHAUSTED" ? (
					<ItemDescription>{REVIEW_BATCH_STATUS_DEFS.BUDGET_EXHAUSTED.description}</ItemDescription>
				) : null}
			</ItemContent>
			<ItemActions className="flex-wrap">
				<span className="text-sm text-muted-foreground">
					{schedule.enabled ? "Schedule on" : "Schedule paused"}
				</span>
				{/* One row per kind, so every row would otherwise answer to the same word. The visible word
				    still opens the name a voice-control user says (WCAG 2.2 SC 2.5.3). */}
				<Button
					variant="outline"
					size="sm"
					disabled={busy}
					pending={action === "toggle"}
					onClick={() => onSetEnabled(schedule, !schedule.enabled)}
				>
					{schedule.enabled ? "Pause" : "Resume"}{" "}
					<span className="sr-only">checking {kindNoun}</span>
				</Button>
				<CollapsibleTrigger
					render={
						<Button variant="outline" size="sm" pending={action === "replace"} disabled={busy} />
					}
				>
					Edit <span className="sr-only">the recurring check on {kindNoun}</span>
				</CollapsibleTrigger>
				<Button
					variant="ghost"
					size="sm"
					disabled={busy}
					pending={action === "delete"}
					onClick={() => setDeleting(schedule)}
				>
					Delete <span className="sr-only">the recurring check on {kindNoun}</span>
				</Button>
			</ItemActions>
			{/* A confirm, not Undo: the API cannot restore a deleted schedule. */}
			<ConfirmDialog
				subject={deleting}
				title={() => `Delete the recurring check on ${kindNoun}?`}
				description={(shown) =>
					shown.enabled
						? "This deletes the schedule and its settings. You cannot undo this. To stop checking for a while, pause it instead."
						: "This deletes the schedule and its settings. You cannot undo this."
				}
				confirmLabel="Delete recurring check"
				onConfirm={onDelete}
				onClose={() => setDeleting(null)}
			/>
			<CollapsibleContent className="w-full border-t pt-4">
				<ScheduleForm
					key={schedule.version}
					kinds={[{ value: schedule.itemKind, label: kind }]}
					initial={schedule}
					pending={action === "replace"}
					disabled={busy}
					onSubmit={(input) => {
						onReplace(schedule, input);
						setEditing(false);
					}}
					onCancel={() => setEditing(false)}
				/>
			</CollapsibleContent>
		</Collapsible>
	);
}

function ScheduleForm({
	kinds,
	initial,
	pending,
	disabled,
	onSubmit,
	onCancel,
}: {
	kinds: { value: string; label: string }[];
	initial: ReviewSchedule | null;
	pending: boolean;
	disabled: boolean;
	onSubmit: (input: ReviewScheduleInput) => void;
	onCancel?: () => void;
}) {
	const id = useId();
	const options = useWorkOptions();
	const [selected, setSelected] = useState<string>();
	const itemKind =
		initial?.itemKind ??
		kinds.find((kind) => kind.value === selected)?.value ??
		kinds[0]?.value ??
		"";
	const [cadence, setCadence] = useState<Cadence>(initial?.cadence ?? "DAILY");
	const [lookbackDays, setLookbackDays] = useState(String(initial?.lookbackDays ?? 2));
	const [budget, setBudget] = useState(initial?.budgetUsd ?? "");
	const [enabled, setEnabled] = useState(initial?.enabled ?? true);
	const [budgetTouched, setBudgetTouched] = useState(false);

	const ofRepositories = reviewsRepositories(itemKind);
	const budgetProblem = ofRepositories ? reviewBudgetError(budget) : null;
	const showBudgetError = budgetTouched && budgetProblem !== null;
	const chosenKind = itemKindNoun(itemKind, 2, options);

	// A tighter cadence can invalidate the window; reset it to a server-accepted value.
	const changeCadence = (next: Cadence) => {
		setCadence(next);
		setLookbackDays(String(LOOKBACK_CEILING[next]));
	};

	const windowItems = lookbackItems(cadence);
	const submit = () => {
		if (budgetProblem !== null) {
			setBudgetTouched(true);
			return;
		}
		onSubmit({
			itemKind,
			cadence,
			lookbackDays: ofRepositories ? null : Number(lookbackDays),
			budgetUsd: ofRepositories ? budget.trim() : null,
			enabled,
		});
	};

	return (
		<div className="space-y-4">
			{/* `FieldGroup` is what `responsive` measures: it opens the `@container/field-group` the
			    orientation's `@md` breakpoint reads. Without it the row is horizontal at every width, and
			    at 320px a 14rem control leaves the label about 60px. */}
			<FieldGroup>
				{initial === null ? (
					<Field orientation="responsive">
						<FieldContent>
							<FieldLabel id={`${id}-kind-label`}>Kind of work</FieldLabel>
							<FieldDescription>One schedule per kind.</FieldDescription>
						</FieldContent>
						<WorkTypeSelect
							items={kinds}
							value={itemKind}
							onChange={setSelected}
							id={`${id}-kind`}
							className="w-full @md/field-group:w-56"
							aria-labelledby={`${id}-kind-label`}
						/>
					</Field>
				) : null}

				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel id={`${id}-cadence-label`}>How often</FieldLabel>
						<FieldDescription>Runs on its own. There is nothing to start by hand.</FieldDescription>
					</FieldContent>
					<Select items={CADENCES} value={cadence} onValueChange={requireSelection(changeCadence)}>
						<SelectTrigger id={`${id}-cadence`} className="w-full @md/field-group:w-56">
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-labelledby={`${id}-cadence-label`} />
					</Select>
				</Field>

				{ofRepositories ? (
					<Field orientation="responsive" invalid={showBudgetError}>
						<FieldContent>
							<FieldLabel>Budget for all {chosenKind} (USD)</FieldLabel>
							<FieldDescription>
								Each scheduled check reviews one {itemKindNoun(itemKind, 1, options)} at a time, up
								to this amount in total. Spending it ends only that run.
							</FieldDescription>
							{showBudgetError ? <FieldError match>{budgetProblem}</FieldError> : null}
						</FieldContent>
						<Input
							name="schedule-budget"
							inputMode="decimal"
							autoComplete="off"
							placeholder="25"
							value={budget}
							onChange={(event) => setBudget(event.currentTarget.value)}
							onBlur={() => setBudgetTouched(true)}
							className="w-full @md/field-group:w-56"
						/>
					</Field>
				) : (
					<Field orientation="responsive">
						<FieldContent>
							<FieldLabel id={`${id}-window-label`}>How far back each time</FieldLabel>
							<FieldDescription>
								Overlapping on purpose: work missed once still gets a second chance, and work
								already reviewed is never paid for twice.
							</FieldDescription>
						</FieldContent>
						<Select
							items={windowItems}
							value={lookbackDays}
							onValueChange={requireSelection(setLookbackDays)}
						>
							<SelectTrigger id={`${id}-window`} className="w-full @md/field-group:w-56">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-labelledby={`${id}-window-label`} />
						</Select>
					</Field>
				)}

				{initial === null ? null : (
					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel>Keep checking</FieldLabel>
							<FieldDescription>
								Turn this off to pause the schedule without losing it.
							</FieldDescription>
						</FieldContent>
						<Switch id={`${id}-enabled`} checked={enabled} onCheckedChange={setEnabled} />
					</Field>
				)}
			</FieldGroup>

			<div className="flex flex-wrap items-center gap-3">
				<Button pending={pending} disabled={pending || disabled} onClick={submit}>
					{initial === null ? `Start checking ${chosenKind}` : "Save schedule"}
				</Button>
				{onCancel ? (
					<Button variant="outline" disabled={pending} onClick={onCancel}>
						Cancel
					</Button>
				) : null}
				<p className="text-sm text-muted-foreground">
					Every check can start reviews, so this authorizes the AI spend for all of them, not just
					the first.
				</p>
			</div>
		</div>
	);
}
