import { MilestoneIcon } from "lucide-react";
import { type ReactNode, type Ref, useId, useState } from "react";

import type { OwnMentoringPlan } from "@/api/types.gen";
import { daysText, PLAN_WITHOUT_NAME } from "@/areas/mentor/admin/plans/plan-words";
import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { EmptyState } from "@/components/common/EmptyState";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { definitionFor } from "@/components/common/status-def";
import { StatusBadge } from "@/components/common/StatusBadge";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Section } from "@/components/layout/Section";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDate, formatUtcDayRange } from "@/lib/dates";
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

/** The published Mentoring Plans of the person, with their own dates. Only they see what they change here. */
export function OwnMentoringPlansPage({ state }: OwnMentoringPlansPageProps) {
	const headingId = useId();
	return (
		<PageLayout className="max-w-4xl space-y-10">
			<PageHeader
				icon={<MilestoneIcon />}
				title="Your Mentoring Plans"
				description="What you work toward, with your own dates. What you change here is only for you. Nobody else sees it, and the plan stays the same for everybody else."
				headingId={headingId}
			/>
			{state.status === "loading" && (
				<div role="region" aria-label="Loading your plans" aria-busy="true" className="space-y-3">
					<Skeleton className="h-8 w-64" />
					<Skeleton className="h-48 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your plans"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" &&
				(state.plans.length === 0 ? (
					<EmptyState
						icon={<MilestoneIcon />}
						title="No Mentoring Plans yet"
						headingLevel={2}
						description="A plan says what you work toward, with milestones and their dates. It appears here when an admin of this workspace publishes it for you."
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
				description="Nobody sees you as the person to ask any more. You still see the plan only if it is also for you. Only an admin can name you again."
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
	const { name = PLAN_WITHOUT_NAME, goal, startsOn, endsOn } = own.plan;
	const milestones = milestonesOf(own);
	const next = nextMilestone(milestones);
	return (
		<Section title={name} size="lg">
			<p className="max-w-2xl text-sm wrap-anywhere whitespace-pre-line">{goal}</p>
			{hasText(startsOn) && hasText(endsOn) && (
				<p className="text-sm text-muted-foreground">
					{formatUtcDayRange(new Date(startsOn), new Date(endsOn))}
				</p>
			)}
			{contact}
			<p className="text-sm wrap-anywhere">
				{next === undefined ? (
					"You have no open milestone in this plan."
				) : (
					<>
						Next: <strong className="font-medium">{next.name}</strong>, {dateText(next.date)}
					</>
				)}
			</p>
			<ol aria-label={`Milestones of ${name}`} className="divide-y rounded-lg border">
				{milestones.map((milestone) => (
					<MilestoneRow
						key={milestone.milestone}
						planId={own.id}
						milestone={milestone}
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
					You are the person to ask about this plan. The people who see the plan see your name.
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
				If you have a question about this plan, ask {contactName}.
			</p>
		)
	);
}

function MilestoneRow({
	planId,
	milestone: own,
	pendingChanges,
	onChange,
	onMove,
}: PlanActions & { planId: string; milestone: PersonalMilestone }) {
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
		props: { variant: "outline" | "ghost"; ref?: Ref<HTMLButtonElement> },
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
				{saving ? "Saving…" : label}
				<span className="sr-only">: {name}</span>
			</Button>
		);
	};

	return (
		<li
			id={id}
			tabIndex={-1}
			className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3 px-4 py-3 focus-visible:outline-hidden"
		>
			<div className="min-w-0 space-y-1">
				<div className="flex flex-wrap items-center gap-2">
					<h3 className="text-sm font-medium wrap-anywhere">{name}</h3>
					{!open && <StatusBadge def={definitionFor(OWN_MILESTONE_STATUS_DEFS, status)} />}
				</div>
				<p className="text-sm">
					{dateText(date)}
					{daysLater > 0 && (
						<span className="text-muted-foreground">
							, {daysText(daysLater)} later than the plan’s {dateText(planDate)}
						</span>
					)}
				</p>
				{doneAt != null && (
					<p className="text-sm text-muted-foreground">
						You marked it as done on {formatDate(doneAt)}.
					</p>
				)}
			</div>
			<div className="flex flex-wrap items-center gap-2">
				{open
					? changeButton(
							"Mark as done",
							{ status: "DONE", daysLater },
							`Marks ${name} as done, for you alone.`,
							{ variant: "outline" },
						)
					: changeButton(
							status === "DONE" ? "Mark as not done" : "Bring back",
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
							Move<span className="sr-only">: {name}</span>
						</Button>
						{daysLater > 0 &&
							changeButton(
								"Use the plan’s date",
								{ status, daysLater: 0 },
								`Moves ${name} back to the date of the plan, for you alone.`,
								{ variant: "ghost", ref: planDateRef },
							)}
						{changeButton(
							"Leave out",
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
