import { ArchiveIcon, CircleCheckIcon, PencilLineIcon } from "lucide-react";

import type { ProgramPreview, ProgramSummary, WeeklyProgramMoment } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

import type { StepRow, MomentRow } from "./program-form";

type ProgramTimeline = ProgramPreview["timelines"][number];
type PreviewMoment = ProgramTimeline["moments"][number];

export const PROGRAM_STATUS_DEFS = {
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
		description: "Members included in this program can see it.",
	},
	WITHDRAWN: {
		label: "Withdrawn",
		icon: ArchiveIcon,
		badgeVariant: "secondary",
		description: "Members cannot see the program until an admin publishes it again.",
	},
} satisfies StatusDefs<ProgramSummary["status"]>;

export const PROGRAM_WITHOUT_NAME = "Program without a name";

export const WEEKDAY_LABELS: Record<NonNullable<WeeklyProgramMoment["day"]>, string> = {
	MONDAY: "Monday",
	TUESDAY: "Tuesday",
	WEDNESDAY: "Wednesday",
	THURSDAY: "Thursday",
	FRIDAY: "Friday",
	SATURDAY: "Saturday",
	SUNDAY: "Sunday",
};

/** The people of the preview. No member of a workspace is one of them. */
export const INVENTED_PEOPLE: Record<
	ProgramTimeline["person"],
	{ name: string; situation: string }
> = {
	ON_TIME: { name: "Ana", situation: "Reaches each step on its day." },
	DONE_EARLY: {
		name: "Milo",
		situation: "Has the first step done when the program starts.",
	},
	NEEDS_MORE_TIME: {
		name: "Noor",
		situation: "Moves the first step three days later.",
	},
	ONLY_WHEN_ASKED: {
		name: "Sam",
		situation: "Did not say yes to messages about the program.",
	},
};

export const SILENCE_REASONS: Record<NonNullable<PreviewMoment["silence"]>, string> = {
	NO_YES: "no yes to messages",
	PAUSED: "messages are paused",
	STEP_LEFT_OUT: "step left out",
	STEP_DONE: "step already done",
	MISSED: "too late for this moment",
	UNREAD_MESSAGE: "last message still unread",
	WROTE_TODAY: "already wrote that day",
};

export function stepName(steps: readonly StepRow[], key: string): string {
	const name = steps.find((step) => step.key === key)?.name ?? "";
	return name.trim() === "" ? "a step without a name" : name;
}

export const daysText = (count: number) => (count === 1 ? "1 day" : `${count} days`);

/** When a moment comes, such as "3 days before First demo at 09:00". */
export function momentText(moment: MomentRow, steps: readonly StepRow[]): string {
	const time = moment.time === "" ? "" : ` at ${moment.time}`;
	if (moment.type === "WEEKLY") {
		return `Every ${moment.day === null ? "week" : WEEKDAY_LABELS[moment.day]}${time}`;
	}
	const step = stepName(steps, moment.step);
	return moment.side === "ON"
		? `On the day of ${step}${time}`
		: `${daysText(moment.days ?? 0)} ${moment.side === "BEFORE" ? "before" : "after"} ${step}${time}`;
}
