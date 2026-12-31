import { cn } from "cn";
import {
	BookOpenIcon,
	CircleCheckIcon,
	CircleDotDashedIcon,
	CircleOffIcon,
	CircleSlashIcon,
	CircleStopIcon,
	ClockIcon,
	FileCheckIcon,
	FileMinusIcon,
	FileQuestionIcon,
	FileXIcon,
	HourglassIcon,
	LoaderCircleIcon,
	MessageCircleQuestionIcon,
	RecycleIcon,
	RouteIcon,
	SparklesIcon,
	SplitIcon,
	TriangleAlertIcon,
} from "lucide-react";
import {
	definitionFor,
	statusToneClass,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";
import {
	OWN_REVIEW_STATUS_DEFS,
	REVIEW_STATUS_DEFS,
	type KnownReviewStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { formatCostUsd } from "@/lib/money";
import type { Coverage, ReviewState, StepKind, StepState } from "./live-review";

export const STEP_STATE_DEFS: StatusDefs<StepState> = {
	queued: {
		label: "Queued",
		icon: ClockIcon,
		badgeVariant: "outline",
		description: "It waits for its turn.",
	},
	running: {
		label: "Running",
		icon: LoaderCircleIcon,
		badgeVariant: "default",
		description: "It works now.",
	},
	waiting: {
		label: "Waiting",
		icon: HourglassIcon,
		badgeVariant: "outline",
		description: "It waits for a reply or for another step.",
	},
	finished: {
		label: "Finished",
		icon: CircleCheckIcon,
		badgeVariant: "secondary",
		description: "It ran to its end.",
	},
	failed: {
		label: "Failed",
		icon: TriangleAlertIcon,
		badgeVariant: "destructive",
		description: "It ended without doing its work. This says nothing about the reviewed work.",
	},
	stopped: {
		label: "Canceled",
		icon: CircleStopIcon,
		badgeVariant: "outline",
		description: "Someone canceled the review before it ran to its end.",
	},
	reused: {
		label: "Reused",
		icon: RecycleIcon,
		badgeVariant: "secondary",
		description: "Its input did not change, so it uses what its last run recorded.",
	},
	skipped: {
		label: "Skipped",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "The workflow took another branch.",
	},
};

const REVIEW_STATUS = {
	queued: "QUEUED",
	running: "RUNNING",
	finished: "COMPLETE",
	partial: "PARTIAL",
	failed: "FAILED",
	stopped: "CANCELLED",
} satisfies Record<Exclude<ReviewState, "stopping">, KnownReviewStatus>;

const CANCELING_DEF = {
	label: "Canceling",
	icon: CircleDotDashedIcon,
	badgeVariant: "outline",
	description: "Someone canceled the review. Its workflows end their current step.",
} satisfies StatusDef;

/** The status of a review, in the words that the reader's other pages use for it. */
export function reviewStateDef(state: ReviewState, personal: boolean): StatusDef {
	if (state === "stopping") {
		return CANCELING_DEF;
	}
	return (personal ? OWN_REVIEW_STATUS_DEFS : REVIEW_STATUS_DEFS)[REVIEW_STATUS[state]];
}

/** A check that ended without a result. It is never an outcome. */
export const NOT_REVIEWED_DEF = {
	label: "Not reviewed",
	icon: CircleOffIcon,
	badgeVariant: "outline",
	description: "This review recorded no result for the practice.",
} as const;

export const STEP_KIND_DEFS: Record<StepKind, { label: string; icon: typeof BookOpenIcon }> = {
	read: { label: "Reads the work", icon: BookOpenIcon },
	model: { label: "Asks a model", icon: SparklesIcon },
	parallel: { label: "Runs its steps side by side", icon: SplitIcon },
	wait: { label: "Asks a person", icon: MessageCircleQuestionIcon },
	step: { label: "Runs code", icon: RouteIcon },
};

export const COVERAGE_DEFS: StatusDefs<Coverage> = {
	read: {
		label: "Read",
		icon: FileCheckIcon,
		badgeVariant: "secondary",
		description: "The review read all of it.",
	},
	partial: {
		label: "Read in part",
		icon: FileMinusIcon,
		badgeVariant: "warning",
		description: "The review read a part of it.",
	},
	notRead: {
		label: "Not read",
		icon: FileXIcon,
		badgeVariant: "outline",
		description: "The review left it out.",
	},
	unavailable: {
		label: "Couldn’t load",
		icon: FileQuestionIcon,
		badgeVariant: "destructive",
		description: "The tool did not return it.",
	},
};

/** A cost in words. Null: a call has no recorded price. Zero: every call has a price, and the model costs nothing. */
export function costText(cost: number | null) {
	if (cost === null) {
		return "Price unavailable";
	}
	return cost === 0 ? "Free" : formatCostUsd(cost);
}

/** An icon that turns only while its step runs. */
export function StateIcon({ state, className }: { state: StepState; className?: string }) {
	const { icon: Icon, badgeVariant } = definitionFor(STEP_STATE_DEFS, state);
	return (
		<Icon
			aria-hidden
			className={cn(
				"size-4 shrink-0",
				statusToneClass(badgeVariant),
				state === "running" && "motion-safe:animate-spin",
				className,
			)}
		/>
	);
}
