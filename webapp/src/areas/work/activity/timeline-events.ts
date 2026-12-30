import type { ActivityWork, UserInfo, ReviewResultCounts } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import type { Glyph } from "@/integrations/define-integration";
import { isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { activityKind, type ActivityGrammar, type ActivityKind } from "./activity-kind-defs";

export interface TimelineEvent {
	at: Date;
	decisive: boolean;
	label: string;
	actor?: Pick<UserInfo, "reference"> & { id?: number };
	icon: Glyph;
	ink?: string;
	reviewId?: string;
}

export interface TimelineRow {
	item: ActivityWork;
	events: TimelineEvent[];
	omitted: number;
	cutoff?: Date;
}

const eventLabels: Partial<Record<ActivityKind, string>> = {
	COMMENTED: "Commented",
	CODE_COMMENTED: "Commented on code",
	REVIEW_COMMENTED: "Reviewed with comments",
};

/** Credit on a merge or closure belongs to the author. It does not identify who acted. */
export function activityEvent(
	kind: ActivityKind,
	at: Date,
	credited: UserInfo | undefined,
	grammar: ActivityGrammar,
): TimelineEvent {
	const def = activityKind(kind, grammar);
	const actor =
		"credit" in def && def.credit === "actor" && isVisibleReference(credited?.reference)
			? credited
			: undefined;
	return {
		at,
		actor,
		label: eventLabels[kind] ?? def.label,
		icon: def.icon,
		ink: "ink" in def ? def.ink : "text-muted-foreground",
		decisive: def.chip === "label" && kind !== "REVIEW_COMMENTED" && "credit" in def,
	};
}

export function reviewEvent(reviewId: string, at: Date, counts: ReviewResultCounts): TimelineEvent {
	const parts = [
		[counts.met, OUTCOME_DEFS.MET],
		[counts.notMet, OUTCOME_DEFS.NOT_MET],
		[counts.doesNotApply, OUTCOME_DEFS.DOES_NOT_APPLY],
		[counts.couldNotDetermine, OUTCOME_DEFS.COULD_NOT_DETERMINE],
	] as const;
	const totals = parts
		.filter(([n]) => n > 0)
		.map(([n, def]) => `${formatNumber(n)} ${def.label.toLowerCase()}`);
	return {
		at,
		reviewId,
		decisive: true,
		icon: HephaestusMark,
		label: ["Reviewed", totals.join(", ")].filter(Boolean).join(" · "),
	};
}

export function timelineRow(
	item: ActivityWork,
	dated: TimelineEvent[],
	review?: TimelineEvent,
): TimelineRow {
	const total = item.actions.reduce((sum, action) => sum + action.count, 0);
	const omitted = Math.max(0, total - dated.length);
	const events = [...dated].sort((a, b) => b.at.getTime() - a.at.getTime());
	const cutoff = omitted > 0 ? events.at(-1)?.at : undefined;
	if (review) {
		events.push(review);
		events.sort((a, b) => b.at.getTime() - a.at.getTime());
	}
	return { item, events, omitted, cutoff };
}
