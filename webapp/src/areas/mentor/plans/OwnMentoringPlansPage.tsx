import { cn } from "cn";
import { MilestoneIcon } from "lucide-react";
import {
	type ReactElement,
	type ReactNode,
	type Ref,
	useEffect,
	useId,
	useRef,
	useState,
} from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { OwnMentoringPlan } from "@/api/types.gen";
import { daysText, PLAN_WITHOUT_NAME } from "@/areas/mentor/admin/plans/plan-words";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useNow } from "@/hooks/use-now";
import { formatUtcDayRange } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import {
	dateText,
	milestonesOf,
	nextMilestone,
	OWN_MILESTONE_STATUS_DEFS,
	type PersonalMilestone,
} from "./own-plan";
import { PlanMilestoneDates, planCalendarDay } from "./PlanMilestoneDates";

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
	step?: string;
	back?: ReactNode;
	detail?: boolean;
	linkToPlan?: (id: string) => ReactElement;
	workspaceName?: string;
}

/** Milestones and dates are private to the member. Changes to the contact affect the shared plan. */
export function OwnMentoringPlansPage({
	state,
	step,
	back,
	detail = false,
	linkToPlan,
	workspaceName,
}: OwnMentoringPlansPageProps) {
	const headingId = useId();
	const selected = detail && state.status === "ready" ? state.plans[0] : undefined;
	let content: ReactNode;
	if (state.status === "ready") {
		if (state.plans.length === 0) {
			content = (
				<EmptyState
					icon={<MilestoneIcon />}
					title={detail ? "Plan unavailable" : "No mentoring plans yet"}
					headingLevel={2}
					description={
						detail
							? undefined
							: "A workspace admin can publish a plan for you or the whole workspace."
					}
				/>
			);
		} else if (linkToPlan === undefined) {
			content = (
				<OwnMentoringPlanSections {...state} headingId={headingId} detail={detail} step={step} />
			);
		} else {
			content = (
				<ItemGroup variant="outline" aria-label="Your mentoring plans">
					{state.plans.map(({ id, plan, inAudience, youAreContact }) => (
						<Item variant="row" role="listitem" key={id}>
							<ItemContent>
								<ItemTitle>
									<InlineLink render={linkToPlan(id)}>{plan.name ?? PLAN_WITHOUT_NAME}</InlineLink>
								</ItemTitle>
								{youAreContact && !inAudience && <ItemDescription>Person to ask</ItemDescription>}
							</ItemContent>
						</Item>
					))}
				</ItemGroup>
			);
		}
	}

	return (
		<PageLayout width="focused">
			<PageHeader
				back={back}
				title={
					detail ? (selected?.plan.name ?? "Mentoring plan") : PAGE_LABELS["your-mentoring-plans"]
				}
				status={selected === undefined ? undefined : workspaceName}
				description={
					detail && selected?.inAudience === true
						? "Only you can see your progress and changes to milestone dates."
						: undefined
				}
				headingId={headingId}
			/>
			{state.status === "loading" && (
				<div role="region" aria-label="Loading your plans" aria-busy="true" className="space-y-3">
					<Skeleton className="h-8 w-64 max-w-full" />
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
			{content}
		</PageLayout>
	);
}

export function OwnMentoringPlanSections({
	plans,
	pendingContactPlan,
	onLeaveContact,
	headingId,
	detail = false,
	embedded = false,
	step,
	...actions
}: OwnMentoringPlansReady & {
	headingId: string;
	detail?: boolean;
	embedded?: boolean;
	step?: string;
}) {
	const [leaving, setLeaving] = useState<OwnMentoringPlan | null>(null);
	return (
		<>
			{plans.map((own) => (
				<PlanSection
					key={own.id}
					own={own}
					detail={detail}
					embedded={embedded}
					step={step}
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
	detail = false,
	embedded = false,
	step,
	...actions
}: PlanActions & {
	own: OwnMentoringPlan;
	contact: ReactNode;
	detail?: boolean;
	embedded?: boolean;
	step?: string;
}) {
	const { name = PLAN_WITHOUT_NAME, goal, startsOn, endsOn, timeZone = "UTC" } = own.plan;
	const milestones = milestonesOf(own);
	const next = nextMilestone(milestones);
	const today = new Date(useNow());
	const dates = [
		startsOn,
		endsOn,
		...milestones.flatMap(({ date, planDate, doneAt }) => [
			date,
			planDate,
			doneAt === undefined ? undefined : planCalendarDay(doneAt, timeZone),
		]),
	]
		.filter(hasText)
		.sort();
	const start = dates[0];
	const end = dates.at(-1);
	const range =
		milestones.length > 1 && start !== undefined && end !== undefined ? { start, end } : undefined;
	const title = detail ? "About this plan" : name;
	const ownTitle = own.inAudience ? "Only you" : "Your role";
	return (
		<Section title={embedded ? ownTitle : title} size="lg">
			{!embedded && <p className="max-w-2xl text-sm wrap-anywhere whitespace-pre-line">{goal}</p>}
			{!embedded && hasText(startsOn) && hasText(endsOn) && (
				<p className="text-sm text-muted-foreground">
					{formatUtcDayRange(new Date(startsOn), new Date(endsOn))} · {timeZone}
				</p>
			)}
			{contact}
			{!own.inAudience && !embedded && (
				<ul aria-label="Plan milestones" className="space-y-2 text-sm">
					{own.plan.milestones?.map((milestone) => (
						<li key={milestone.key}>
							<span className="font-medium">{milestone.name}</span>
							{milestone.date != null && <> · {dateText(milestone.date)}</>}
							{milestone.daysAfterJoining != null && (
								<> · {daysText(milestone.daysAfterJoining)} after joining</>
							)}
						</li>
					))}
				</ul>
			)}
			{own.inAudience && (
				<>
					<p className="text-sm wrap-anywhere">
						{next === undefined ? (
							"No open milestones."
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
								highlighted={step === milestone.milestone}
								dates={
									<PlanMilestoneDates
										milestone={milestone}
										range={range}
										today={today}
										timeZone={timeZone}
									/>
								}
								{...actions}
							/>
						))}
					</ol>
				</>
			)}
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
					Everyone who can open this plan sees your name as the person to ask.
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
	highlighted,
	dates,
	pendingChanges,
	onChange,
	onMove,
}: PlanActions & {
	planId: string;
	milestone: PersonalMilestone;
	highlighted: boolean;
	dates: ReactNode;
}) {
	const id = useId();
	const row = useRef<HTMLLIElement>(null);
	useEffect(() => {
		if (highlighted) {
			row.current?.scrollIntoView({ block: "nearest" });
		}
	}, [highlighted]);
	const leaveOutRef = useFocusOnLeave(id);
	const moveRef = useFocusOnLeave(id);
	const planDateRef = useFocusOnLeave(id);
	const { milestone, name, status, daysLater } = own;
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
				{saving ? "Saving…" : label} <span className="sr-only">({name})</span>
			</Button>
		);
	};

	return (
		<li
			ref={row}
			id={id}
			tabIndex={-1}
			className={cn(
				"flex flex-wrap items-center justify-between gap-x-6 gap-y-3 px-4 py-3 focus-visible:outline-hidden",
				highlighted && "bg-brand/5",
			)}
		>
			<div className="min-w-0 flex-1 basis-52 space-y-1">
				<div className="flex flex-wrap items-center gap-2">
					<h3 className="text-sm font-medium wrap-anywhere">{name}</h3>
					{!open && <StatusBadge def={definitionFor(OWN_MILESTONE_STATUS_DEFS, status)} />}
				</div>
				{dates}
			</div>
			<div className="flex flex-wrap items-center gap-2">
				{open
					? changeButton(
							"Done",
							{ status: "DONE", daysLater },
							`Marks ${name} as done, for you alone.`,
							{ variant: "outline" },
						)
					: changeButton(
							status === "DONE" ? "Undo" : "Bring back",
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
