import {
	CircleCheckIcon,
	HammerIcon,
	ListChecksIcon,
	RulerIcon,
	ShapesIcon,
	SignalIcon,
	SparklesIcon,
	ToggleLeftIcon,
	UserIcon,
	WrenchIcon,
	type LucideIcon,
} from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";

import type { AnswerForm, Evaluator, InconclusiveReason, Reading } from "./picture";

/** Who answers a Check. */
export const EVALUATOR_DEFS: StatusDefs<Evaluator> = {
	RULE: {
		label: "Rule",
		icon: ListChecksIcon,
		badgeVariant: "outline",
		description: "Code decides from facts of the work.",
	},
	TOOL: {
		label: "Tool",
		icon: HammerIcon,
		badgeVariant: "outline",
		description: "A tool such as a linter or a test runner answers.",
	},
	MODEL: {
		label: "Model",
		icon: SparklesIcon,
		badgeVariant: "outline",
		description: "An AI model reads the evidence and answers. It can be wrong.",
	},
	PERSON: {
		label: "Person",
		icon: UserIcon,
		badgeVariant: "outline",
		description: "A person answers.",
	},
};

/** Why a Check has no answer, in one sentence. */
export const INCONCLUSIVE_REASONS: Record<InconclusiveReason, string> = {
	NOT_ENOUGH_EVIDENCE: "There was not enough evidence to answer.",
	EVALUATORS_DISAGREE: "Two looks gave different answers, so there is no answer.",
	BELOW_THRESHOLD: "The answer was not sure enough to stand.",
	REFUSED: "The model declined to answer.",
};

/** How a Check can be answered. */
export const ANSWER_FORM_DEFS: Record<
	AnswerForm,
	{ label: string; icon: LucideIcon; description: string }
> = {
	DECISION: {
		label: "Decision",
		icon: ToggleLeftIcon,
		description: "An explicit requirement is met or not met.",
	},
	RUBRIC: {
		label: "Rubric",
		icon: SignalIcon,
		description: "A quality with a described level for each answer.",
	},
	CATEGORY: {
		label: "Category",
		icon: ShapesIcon,
		description: "Alternatives without an order.",
	},
	MEASUREMENT: {
		label: "Measurement",
		icon: RulerIcon,
		description: "A quantity with its unit and how it is counted.",
	},
};

/**
 * How an answer reads. The fills of one reading differ in strength only, so two options with one
 * reading stay apart in a bar. The icon and the words carry the reading where colour does not.
 */
export const READING_DEFS: Record<
	Reading,
	{ label: string; icon: LucideIcon; tone: string; fills: readonly string[] }
> = {
	STRENGTH: {
		label: "Reads as a strength",
		icon: CircleCheckIcon,
		tone: "text-success",
		fills: ["bg-success", "bg-success/60", "bg-success/35"],
	},
	NEEDS_WORK: {
		label: "Reads as needs work",
		icon: WrenchIcon,
		tone: "text-warning",
		fills: ["bg-warning", "bg-warning/60", "bg-warning/35"],
	},
};
export const NO_READING_FILLS = [
	"bg-muted-foreground",
	"bg-muted-foreground/60",
	"bg-muted-foreground/35",
];
