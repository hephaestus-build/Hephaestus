import {
	BookCheck,
	CircleCheck,
	CircleDashed,
	FlaskConical,
	FlaskConicalOff,
	Minus,
} from "lucide-react";
import type { StatusDefs } from "@/components/patterns/status/status-def";

export const versionStatus = {
	DRAFT: {
		label: "Draft",
		icon: CircleDashed,
		badgeVariant: "secondary",
		description: "You can test this version before you publish it.",
	},
	PUBLISHED: {
		label: "Published",
		icon: BookCheck,
		badgeVariant: "outline",
		description: "You can choose this version for future reviews.",
	},
	IN_USE: {
		label: "In use",
		icon: CircleCheck,
		badgeVariant: "outline",
		description: "Future reviews use this version.",
	},
} satisfies StatusDefs<string>;

export const testStatus = {
	NOT_TESTED: {
		label: "Not tested",
		icon: FlaskConicalOff,
		badgeVariant: "warning",
		description: "No test has finished for this check.",
	},
	TESTED: {
		label: "Tested",
		icon: FlaskConical,
		badgeVariant: "outline",
		description: "A test finished for this check.",
	},
	NOT_NEEDED: {
		label: "No test needed",
		icon: Minus,
		badgeVariant: "secondary",
		description: "No test is needed.",
	},
} satisfies StatusDefs<string>;
