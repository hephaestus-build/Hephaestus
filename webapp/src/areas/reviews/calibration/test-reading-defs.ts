import {
	CheckCheckIcon,
	CheckIcon,
	CircleAlertIcon,
	CircleArrowDownIcon,
	CircleArrowUpIcon,
	CircleDashedIcon,
	CircleXIcon,
	XIcon,
} from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";

export type TestReading =
	| "NOW_WRONG"
	| "STILL_WRONG"
	| "WRONG"
	| "INCOMPLETE"
	| "NO_EXPECTED_ANSWER"
	| "NOW_RIGHT"
	| "STILL_RIGHT"
	| "RIGHT";

/** In the order a reader needs them: what the tested version breaks comes first. */
export const TEST_READING_DEFS: StatusDefs<TestReading> = {
	NOW_WRONG: {
		label: "Now wrong",
		icon: CircleArrowDownIcon,
		badgeVariant: "destructive",
		description: "The version in use gives the expected answer. This version does not.",
	},
	STILL_WRONG: {
		label: "Still wrong",
		icon: XIcon,
		badgeVariant: "warning",
		description: "Neither the version in use nor this version gives the expected answer.",
	},
	WRONG: {
		label: "Wrong",
		icon: CircleXIcon,
		badgeVariant: "destructive",
		description: "This version does not give the expected answer.",
	},
	INCOMPLETE: {
		label: "Incomplete",
		icon: CircleAlertIcon,
		badgeVariant: "outline",
		description: "A test has not run or did not finish, so there is nothing to compare yet.",
	},
	NO_EXPECTED_ANSWER: {
		label: "No expected answer",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "Nobody has decided what this practice must find here.",
	},
	NOW_RIGHT: {
		label: "Now right",
		icon: CircleArrowUpIcon,
		badgeVariant: "success",
		description: "This version gives the expected answer. The version in use does not.",
	},
	STILL_RIGHT: {
		label: "Still right",
		icon: CheckIcon,
		badgeVariant: "secondary",
		description: "Both the version in use and this version give the expected answer.",
	},
	RIGHT: {
		label: "Right",
		icon: CheckCheckIcon,
		badgeVariant: "success",
		description: "This version gives the expected answer.",
	},
};
