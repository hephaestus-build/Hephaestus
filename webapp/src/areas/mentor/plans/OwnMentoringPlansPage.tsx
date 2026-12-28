import { cn } from "cn";
import { CircleDashedIcon, MilestoneIcon } from "lucide-react";
import { type ReactNode, type Ref, useId, useState } from "react";
import { useNow } from "@/hooks/use-now";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { OwnMentoringPlan } from "@/api/types.gen";
import { planDay, daysText, PLAN_WITHOUT_NAME } from "@/areas/mentor/admin/plans/plan-words";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { timeZoneLabel, formatDate, formatUtcDayRange } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import {
	dateText,
	milestonesOf,
	nextMilestone,
	OWN_MILESTONE_STATUS_DEFS,
	type PersonalMilestone,
} from "./own-plan";

/** Everything that the person says about one milestone. It replaces what they said before. */
export interface OwnMilestoneChange extends Pick<
	PersonalMilestone,
	"milestone" | "status" | "daysLater"
> {
	planId: string;
}

interface PlanActions {
	/** The changes that are on their way. */
	pendingChanges: readonly OwnMilestoneChange[];
	onChange: (change: OwnMilestoneChange) => void;
	/** Opens the choice of how many days later. */
	onMove: (planId: string, milestone: string) => void;
}

export interface OwnMentoringPlansReady extends PlanActions {
	plans: readonly OwnMentoringPlan[];
	/** The plan from which the person takes their name off right now. */
	pendingContactPlan?: string;
	onLeaveContact: (planId: string) => void;
}

export interface OwnMentoringPlansPageProps {
	state: PanelState<OwnMentoringPlansReady>;
}

/** Milestones and dates are private to the member. Changes to the contact affect the shared plan. */
export function OwnMentoringPlansPage({ state }: OwnMentoringPlansPageProps) {
	const headingId = useId();
	return (
		<PageLayout width="focused">
			<PageHeader title={PAGE_LABELS["your-mentoring-plans"]} headingId={headingId} />
			{state.status === "loading" && (
				<div role="region" aria-label="Loading your plans" aria-busy="true" className="space-y-3">
					<Skeleton className="h-8 w-64 max-w-full" />
					<Skeleton className="h-48 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="Couldn’t load your plans"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" &&
				(state.plans.length === 0 ? (
					<EmptyState
						icon={<MilestoneIcon />}
						title="No mentoring plans yet"
						headingLevel={2}
						description="A workspace admin can publish a plan for you or the whole workspace."
					/>
				) : (
					<Plans {...state} headingId={headingId} />
				))}
		</PageLayout>
	);
}

function Plans({
	plans,
	pendingContactPlan,
	onLeaveContact,
	headingId,
	...actions
}: OwnMentoringPlansReady & { headingId: string }) {
	const [leaving, setLeaving] = useState<OwnMentoringPlan | null>(null);
	return (
		<>
			{plans.map((own) => (
				<PlanSection
					key={own.id}
					own={own}
					contact={
						<PlanContact
							own={own}
							headingId={headingId}
							pending={pendingContactPlan === own.id}
							onLeave={() => setLeaving(own)}
						/>
					}
					{...actions}
				/>
			))}
			<ConfirmDialog
				subject={leaving}
				title={({ plan }) => `Take your name off “${plan.name ?? PLAN_WITHOUT_NAME}”?`}
				description="Your name disappears from the plan. You lose access unless the plan also applies to you. Only a workspace admin can add you back."
				confirmLabel="Take my name off"
				onConfirm={({ id }) => onLeaveContact(id)}
				onClose={() => setLeaving(null)}
			/>
		</>
	);
}

function PlanSection({
	own,
	contact,
	...actions
}: PlanActions & { own: OwnMentoringPlan; contact: ReactNode }) {
	const { name = PLAN_WITHOUT_NAME, goal, startsOn, endsOn, timeZone } = own.plan;
	const milestones = milestonesOf(own);
	const next = nextMilestone(milestones);
	const now = useNow();
	const today = timeZone == null ? undefined : planDay(now, timeZone);
	return (
		<Section title={name} size="lg">
			<p className="max-w-2xl text-sm wrap-anywhere whitespace-pre-line">{goal}</p>
			{hasText(startsOn) && hasText(endsOn) && (
				<p className="text-sm text-muted-foreground">
					{formatUtcDayRange(new Date(startsOn), new Date(endsOn))}{" "}
					{hasText(timeZone) && timeZoneLabel(timeZone)}
				</p>
			)}
			{contact}
			{next === undefined && <p className="text-sm">No open milestones</p>}
			<ol aria-label={`Milestones of ${name}`} className="divide-y rounded-lg border">
				{milestones.map((milestone) => (
					<MilestoneRow
						key={milestone.milestone}
						planId={own.id}
						milestone={milestone}
						next={next === milestone}
						today={today === milestone.date}
						{...actions}
					/>
				))}
			</ol>
		</Section>
	);
}

function PlanContact({
	own: { contactName, youAreContact },
	headingId,
	pending,
	onLeave,
}: {
	own: OwnMentoringPlan;
	headingId: string;
	pending: boolean;
	onLeave: () => void;
}) {
	const leaveRef = useFocusOnLeave(headingId);
	if (youAreContact) {
		return (
			<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
				<p className="max-w-2xl text-sm">
					Everyone with access to this plan can see your name as the contact.
				</p>
				<Button
					ref={leaveRef}
					variant="outline"
					size="sm"
					pending={pending}
					data-agent-confirm="Takes your name off this plan after you confirm."
					onClick={onLeave}
				>
					{pending ? "Taking your name off…" : "Take my name off"}
				</Button>
			</div>
		);
	}
	return (
		hasText(contactName) && (
			<p data-agent-hidden className="text-sm wrap-anywhere">
				Questions about this plan? Ask {contactName}.
			</p>
		)
	);
}

function MilestoneRow({
	planId,
	milestone: own,

	next,
	today,
	pendingChanges,
	onChange,
	onMove,
}: PlanActions & {
	planId: string;
	milestone: PersonalMilestone;

	next: boolean;
	today: boolean;
}) {
	const id = useId();
	const leaveOutRef = useFocusOnLeave(id);
	const moveRef = useFocusOnLeave(id);
	const planDateRef = useFocusOnLeave(id);
	const { milestone, name, status, date, planDate, daysLater, doneAt } = own;
	const pending = pendingChanges.find(
		(change) => change.planId === planId && change.milestone === milestone,
	);
	const open = status === "OPEN";

	/** A button that replaces what the person says about this milestone. */
	const changeButton = (
		label: string,
		change: Pick<OwnMilestoneChange, "status" | "daysLater">,
		confirm: string,
		props: { variant: "default" | "outline" | "ghost"; ref?: Ref<HTMLButtonElement> },
	) => {
		const saving = pending?.status === change.status && pending.daysLater === change.daysLater;
		return (
			<Button
				size="sm"
				pending={saving}
				disabled={pending !== undefined}
				focusableWhenDisabled
				data-agent-confirm={confirm}
				onClick={() => onChange({ planId, milestone, ...change })}
				{...props}
			>
				{saving ? "Saving…" : label} <span className="sr-only">({name})</span>
			</Button>
		);
	};

	return (
		<li
			id={id}
			tabIndex={-1}
			className={cn(
				"flex flex-wrap items-center justify-between gap-x-6 gap-y-3 px-4 py-3 focus-visible:outline-hidden",
				next && "bg-warm",
			)}
		>
			<div className="min-w-0 flex-1 basis-52 space-y-1">
				<div className="flex flex-wrap items-center gap-2">
					{open && (
						<CircleDashedIcon
							className={cn("size-4", next ? "text-highlight" : "text-muted-foreground")}
							aria-hidden
						/>
					)}
					<h3 className="text-sm font-medium wrap-anywhere">{name}</h3>
					{next && <span className="text-xs font-medium text-highlight">Next</span>}
					{!open && <StatusBadge def={definitionFor(OWN_MILESTONE_STATUS_DEFS, status)} />}
				</div>
				<p className="text-sm text-muted-foreground tabular-nums">
					{today && <strong className="me-2 font-medium text-foreground">Today</strong>}
					{dateText(date)}
					{daysLater > 0 && (
						<span className="text-muted-foreground">
							, {daysText(daysLater)} later than the plan’s {dateText(planDate)}
						</span>
					)}
				</p>
				{doneAt != null && (
					<p className="text-sm text-muted-foreground tabular-nums">
						Marked as done on {formatDate(doneAt)}.
					</p>
				)}
			</div>
			<div className="flex flex-wrap items-center gap-2">
				{open
					? changeButton(
							"Mark done",
							{ status: "DONE", daysLater },
							`Marks ${name} as done, for you alone.`,
							{ variant: next ? "default" : "outline" },
						)
					: changeButton(
							status === "DONE" ? "Undo" : "Reopen",
							{ status: "OPEN", daysLater },
							`Opens ${name} again, for you alone.`,
							{ variant: "outline" },
						)}
				{open && (
					<>
						<Button
							ref={moveRef}
							variant="ghost"
							size="sm"
							disabled={pending !== undefined}
							focusableWhenDisabled
							onClick={() => onMove(planId, milestone)}
						>
							Move <span className="sr-only">({name})</span>
						</Button>
						{daysLater > 0 &&
							changeButton(
								"Use the plan’s date",
								{ status, daysLater: 0 },
								`Moves ${name} back to the date of the plan, for you alone.`,
								{ variant: "ghost", ref: planDateRef },
							)}
						{changeButton(
							"Skip",
							{ status: "LEFT_OUT", daysLater },
							`Leaves ${name} out, for you alone.`,
							{ variant: "ghost", ref: leaveOutRef },
						)}
					</>
				)}
			</div>
		</li>
	);
}
