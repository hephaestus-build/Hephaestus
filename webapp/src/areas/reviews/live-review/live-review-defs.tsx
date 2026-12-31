import { cn } from "cn";
import {
	BookOpenIcon,
	CircleCheckIcon,
	CircleDotDashedIcon,
	CircleOffIcon,
	CircleSlashIcon,
	CircleStopIcon,
	ClockIcon,
	HourglassIcon,
	LoaderCircleIcon,
	MessageCircleQuestionIcon,
	RecycleIcon,
	RouteIcon,
	SendIcon,
	Trash2Icon,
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
import type { CommentState, ReviewState, StepKind, StepState } from "./live-review";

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

export const COMMENT_STATE_DEFS: StatusDefs<CommentState> = {
	waiting: {
		label: "Waiting",
		icon: ClockIcon,
		badgeVariant: "outline",
		description: "Hephaestus has not sent it yet.",
	},
	sending: {
		label: "Being sent",
		icon: SendIcon,
		badgeVariant: "secondary",
		description: "Hephaestus is sending it now.",
	},
	sent: {
		label: "Sent",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "It was posted on the work.",
	},
	unconfirmed: {
		label: "Not confirmed",
		icon: MessageCircleQuestionIcon,
		badgeVariant: "warning",
		description: "Hephaestus sent it, and nobody could confirm that it is on the work.",
	},
	leftOut: {
		label: "Left out",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "Hephaestus decided not to post it on the work.",
	},
	removed: {
		label: "Removed",
		icon: Trash2Icon,
		badgeVariant: "outline",
		description: "Hephaestus removed it from the work.",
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
