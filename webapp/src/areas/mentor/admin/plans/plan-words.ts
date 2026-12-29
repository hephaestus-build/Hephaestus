import { ArchiveIcon, CircleCheckIcon, PencilLineIcon } from "lucide-react";

import type { MentoringPlanPreview, MentoringPlanSummary, WeeklyPlanMoment } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

import type { MilestoneRow, MomentRow } from "./plan-form";

type PlanTimeline = MentoringPlanPreview["timelines"][number];
type PlanStep = PlanTimeline["steps"][number];

export const PLAN_STATUS_DEFS = {
	DRAFT: {
		label: "Draft",
		icon: PencilLineIcon,
		badgeVariant: "outline",
		description: "Only workspace admins can see the draft.",
	},
	PUBLISHED: {
		label: "Published",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "Members included in this plan can see it.",
	},
	WITHDRAWN: {
		label: "Withdrawn",
		icon: ArchiveIcon,
		badgeVariant: "secondary",
		description: "Members can’t see the plan until an admin publishes it again.",
	},
} satisfies StatusDefs<MentoringPlanSummary["status"]>;

export const PLAN_WITHOUT_NAME = "Untitled plan";

export const WEEKDAY_LABELS: Record<NonNullable<WeeklyPlanMoment["day"]>, string> = {
	MONDAY: "Monday",
	TUESDAY: "Tuesday",
	WEDNESDAY: "Wednesday",
	THURSDAY: "Thursday",
	FRIDAY: "Friday",
	SATURDAY: "Saturday",
	SUNDAY: "Sunday",
};

/** The people of the preview. No member of a workspace is one of them. */
export const INVENTED_PEOPLE: Record<PlanTimeline["person"], { name: string; situation: string }> =
	{
		ON_TIME: { name: "Ana", situation: "Reaches each milestone on its day." },
		DONE_EARLY: {
			name: "Milo",
			situation: "Has already completed the first milestone when the plan starts.",
		},
		NEEDS_MORE_TIME: {
			name: "Noor",
			situation: "Postpones the first milestone by three days.",
		},
		ONLY_WHEN_ASKED: {
			name: "Sam",
			situation: "Hasn’t opted in to plan messages.",
		},
	};

export const SILENCE_REASONS: Record<NonNullable<PlanStep["silence"]>, string> = {
	NO_YES: "no consent to plan messages",
	PAUSED: "messages are paused",
	MILESTONE_LEFT_OUT: "milestone skipped",
	MILESTONE_DONE: "milestone already done",
	MISSED: "too late for this moment",
	UNREAD_MESSAGE: "last message still unread",
	WROTE_TODAY: "already sent a message that day",
};

export function milestoneName(milestones: readonly MilestoneRow[], key: string): string {
	const name = milestones.find((milestone) => milestone.key === key)?.name ?? "";
	return name.trim() === "" ? "a milestone without a name" : name;
}

export const daysText = (count: number) => (count === 1 ? "1 day" : `${count} days`);

/** When a moment comes, such as "3 days before First demo at 09:00". */
export function momentText(moment: MomentRow, milestones: readonly MilestoneRow[]): string {
	const time = moment.time === "" ? "" : ` at ${moment.time}`;
	if (moment.type === "WEEKLY") {
		return `Every ${moment.day === null ? "week" : WEEKDAY_LABELS[moment.day]}${time}`;
	}
	const milestone = milestoneName(milestones, moment.milestone);
	return moment.side === "ON"
		? `On the day of ${milestone}${time}`
		: `${daysText(moment.days ?? 0)} ${moment.side === "BEFORE" ? "before" : "after"} ${milestone}${time}`;
}

/** Match the ISO dates in the plan in its own time zone, including around midnight. */
export function planDay(now: number, timeZone: string) {
	return new Intl.DateTimeFormat("sv-SE", { timeZone }).format(now);
}
