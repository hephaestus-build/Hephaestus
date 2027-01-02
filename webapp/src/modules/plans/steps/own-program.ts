import { CircleCheckIcon, CircleDashedIcon, CircleSlashIcon } from "lucide-react";

import type { OwnProgram, OwnStep } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";
import { formatCalendarDate } from "@/lib/dates";

/** Where a step stands for the person. Left out comes before what the step was when they left it out. */
type OwnStepState = OwnStep["status"] | "LEFT_OUT";

export const stateOf = ({ status, leftOut }: Pick<OwnStep, "status" | "leftOut">): OwnStepState =>
	leftOut ? "LEFT_OUT" : status;

export const OWN_STEP_STATE_DEFS = {
	OPEN: {
		label: "Open",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "You have not reached this step yet.",
	},
	DONE: {
		label: "Done",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "You marked this step as done.",
	},
	LEFT_OUT: {
		label: "Left out",
		icon: CircleSlashIcon,
		badgeVariant: "secondary",
		description: "You left this step out for yourself.",
	},
} satisfies StatusDefs<OwnStepState>;

/** A step of a program with its name and what the person changed about it. */
export interface PersonalStep extends OwnStep {
	name: string;
}

/** The steps by their original due date, so a step keeps its place when the person moves it. */
export function stepsOf({ program, ownSteps }: OwnProgram): PersonalStep[] {
	return ownSteps
		.map((own) => ({
			...own,
			name: program.steps?.find(({ key }) => key === own.step)?.name ?? "",
		}))
		.sort((one, other) => one.originallyDueOn.localeCompare(other.originallyDueOn));
}

/** The open step that is due first for the person, also when its due date has passed. */
export function nextStep(steps: readonly PersonalStep[]): PersonalStep | undefined {
	return steps
		.filter((step) => stateOf(step) === "OPEN")
		.sort((one, other) => one.dueOn.localeCompare(other.dueOn))[0];
}

/** A calendar date of the API, such as "2027-01-22", as "22 January 2027". */
export const dateText = (date: string) => formatCalendarDate(new Date(date));

const DAY_MS = 24 * 60 * 60 * 1000;

export const daysLaterText = (date: string, days: number) =>
	formatCalendarDate(new Date(Date.parse(date) + days * DAY_MS));
