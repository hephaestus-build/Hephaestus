import { CircleCheckIcon, CircleDashedIcon, CircleSlashIcon } from "lucide-react";

import type { OwnMentoringPlan, OwnMilestone } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";
import { DATE_LOCALE, formatCalendarDate } from "@/lib/dates";

export const OWN_MILESTONE_STATUS_DEFS = {
	OPEN: {
		label: "Open",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "You have not reached this milestone yet.",
	},
	DONE: {
		label: "Done",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "You marked this milestone as done.",
	},
	LEFT_OUT: {
		label: "Left out",
		icon: CircleSlashIcon,
		badgeVariant: "secondary",
		description: "You left this milestone out for yourself.",
	},
} satisfies StatusDefs<OwnMilestone["status"]>;

/** A milestone of a plan with its name and what the person changed about it. */
export interface PersonalMilestone extends OwnMilestone {
	name: string;
}

/** The milestones by the date of the plan, so a milestone keeps its place when the person moves it. */
export function milestonesOf({ plan, ownMilestones }: OwnMentoringPlan): PersonalMilestone[] {
	return ownMilestones
		.map((own) => ({
			...own,
			name: plan.milestones?.find(({ key }) => key === own.milestone)?.name ?? "",
		}))
		.sort((one, other) => one.planDate.localeCompare(other.planDate));
}

/** The open milestone with the earliest date of the person, also when that date has passed. */
export function nextMilestone(
	milestones: readonly PersonalMilestone[],
): PersonalMilestone | undefined {
	return milestones
		.filter(({ status }) => status === "OPEN")
		.sort((one, other) => one.date.localeCompare(other.date))[0];
}

/** A calendar date of the API, such as "2027-01-22", as "22 January 2027". */
export const dateText = (date: string) => formatCalendarDate(new Date(date));

const DAY_MS = 24 * 60 * 60 * 1000;
const WEEKDAY = new Intl.DateTimeFormat(DATE_LOCALE, { weekday: "long", timeZone: "UTC" });

/** Use the weekday when the plan date is at most seven calendar days ahead of the reader. */
export function nearDateText(date: string, today: Date): string {
	const planDay = Date.parse(date);
	const currentDay = Date.UTC(today.getFullYear(), today.getMonth(), today.getDate());
	const daysAhead = (planDay - currentDay) / DAY_MS;
	return daysAhead >= 0 && daysAhead <= 7 ? WEEKDAY.format(planDay) : dateText(date);
}

export const daysLaterText = (date: string, days: number) =>
	formatCalendarDate(new Date(Date.parse(date) + days * DAY_MS));
