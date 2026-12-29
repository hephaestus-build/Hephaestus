import {
	CircleCheckIcon,
	CircleHelpIcon,
	CircleSlashIcon,
	LoaderIcon,
	TriangleAlertIcon,
} from "lucide-react";
import type { ModelAssignment } from "@/api/types.gen";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";

import {
	UNKNOWN_DATA_HANDLING_DEF,
	DATA_HANDLING_DEFS,
	DATA_HANDLING_TIERS,
} from "@/components/practice-vocabulary/data-handling-defs";

export type ReviewModelState =
	| { status: "loading" }
	| { status: "error" }
	| { status: "ready"; binding?: ModelAssignment };

export function reviewModelRunnable(model: ReviewModelState): boolean {
	return model.status === "ready" && model.binding?.ready === true && model.binding.enabled;
}

export interface ReviewReadinessState {
	enabled: boolean;
	model: ReviewModelState;
}

export type ReviewReadinessTone = "ready" | "checking" | "unconfirmed" | "blocked" | "off";

export const REVIEW_READINESS_DEFS: StatusDefs<ReviewReadinessTone> = {
	ready: {
		label: "Reviews can start",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description:
			"Practice reviews are on and a review model is ready. Members who chose No AI get no review. Members who chose In-house get one only from an In-house model. Feedback mode decides separately where observations become feedback.",
	},
	checking: {
		label: "Checking reviews",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "Looking up whether a review model is ready…",
	},
	unconfirmed: {
		label: "Reviews cannot be confirmed",
		icon: CircleHelpIcon,
		badgeVariant: "warning",
		description: "Practice reviews are on, but we could not check whether a review model is ready.",
	},
	blocked: {
		label: "No review model is ready",
		icon: TriangleAlertIcon,
		badgeVariant: "warning",
		description:
			"Practice reviews are on, but no review model is ready. Only practices that need no model can run.",
	},
	off: {
		label: "Reviews are off",
		icon: CircleSlashIcon,
		badgeVariant: "warning",
		description: "Practice reviews are off in this workspace, so nothing below takes effect yet.",
	},
};

export function reviewReadinessTone({ enabled, model }: ReviewReadinessState): ReviewReadinessTone {
	if (!enabled) {
		return "off";
	}
	if (model.status === "loading") {
		return "checking";
	}
	if (model.status === "error") {
		return "unconfirmed";
	}
	if (!reviewModelRunnable(model)) {
		return "blocked";
	}
	return "ready";
}

/**
 * The registry sentence, except that a running review model is named by its declared data handling:
 * the banner says which tier is in force when a practice needs a model.
 */
export function reviewReadinessDescription(readiness: ReviewReadinessState): string {
	const tone = reviewReadinessTone(readiness);
	if (tone !== "ready" || readiness.model.status !== "ready" || !readiness.model.binding) {
		return REVIEW_READINESS_DEFS[tone].description;
	}
	const tier = readiness.model.binding.dataHandlingTier;
	const model =
		tier === "UNDECLARED"
			? "a review model with no declared data handling is ready"
			: `a review model declared as ${definitionFor(DATA_HANDLING_DEFS, tier, UNKNOWN_DATA_HANDLING_DEF).label} is ready`;
	const leftOut = readiness.model.binding.servedTiers.includes("IN_HOUSE")
		? "No AI"
		: "No AI or In-house";
	return `Practice reviews are on and ${model}. It reviews the work of every member except those who chose ${leftOut}. Feedback mode decides separately where observations become feedback.`;
}

export function availableReviewBinding(bindings: ModelAssignment[]): ModelAssignment | undefined {
	const reviews = bindings.filter((binding) => binding.purpose === "PRACTICE_REVIEW");
	const ready = reviews
		.filter((binding) => binding.enabled && binding.ready)
		.sort(
			(a, b) =>
				DATA_HANDLING_TIERS.indexOf(a.dataHandlingTier) -
				DATA_HANDLING_TIERS.indexOf(b.dataHandlingTier),
		);
	return ready[0] ?? reviews[0];
}

/** Whether a practice review binding serves members now, as the server's served tiers report it. */
export function reviewModelServes(bindings: readonly ModelAssignment[]): boolean {
	return bindings.some(
		(binding) => binding.purpose === "PRACTICE_REVIEW" && binding.servedTiers.length > 0,
	);
}
