import type { ActivityWork, SourceActivity, UserInfo, VisibleReference } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { statusValues } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import type { Glyph } from "@/integrations/define-integration";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { activityKind, type ActivityGrammar, type ActivityKind } from "./activity-kind-defs";

/** An account ID alone does not give the reader a name for the author or actor. */
export function hasActivityName(person?: VisibleReference): person is VisibleReference {
	return (
		isAvailableReference(person) &&
		(hasText(person.title?.trim()) || hasText(person.nativeLabel?.trim()))
	);
}

export interface TimelineEvent {
	at: Date;
	decisive: boolean;
	label: string;
	actor?: Pick<UserInfo, "reference"> & { id?: number };
	icon: Glyph;
	ink?: string;
	reviewId?: string;
	reviewedPerson?: NonNullable<ActivityWork["outcome"]>["reviewedPerson"];
	person?: { login: string; source: string };
}

export interface TimelineRow {
	item: ActivityWork & { latestActor?: VisibleReference; activity?: SourceActivity };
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

function reviewEvent({
	reviewId,
	reviewedPerson,
	recordedAt,
	counts,
}: NonNullable<ActivityWork["outcome"]>): TimelineEvent {
	const totals = statusValues(OUTCOME_DEFS).flatMap((code) => {
		const n = counts[code] ?? 0;
		return n > 0 ? [`${formatNumber(n)} ${OUTCOME_DEFS[code].label.toLowerCase()}`] : [];
	});
	return {
		at: recordedAt,
		reviewedPerson,
		reviewId,
		decisive: true,
		icon: HephaestusMark,
		label: [
			reviewedPerson ? `Review of ${reviewedPerson.displayName}’s work` : "Your review",
			totals.join(", "),
		]
			.filter(Boolean)
			.join(" · "),
	};
}

/** A review is separate from the provider's page limit. */
export function withReview(events: TimelineEvent[], outcome: ActivityWork["outcome"]) {
	return outcome
		? [...events, reviewEvent(outcome)].sort((a, b) => b.at.getTime() - a.at.getTime())
		: events;
}

export function timelineRow(
	item: TimelineRow["item"],
	grammar: ActivityGrammar,
	personSource?: string,
): TimelineRow {
	const total = item.actions.reduce((sum, action) => sum + action.count, 0);
	const omitted = Math.max(0, total - item.occurrences.length);
	const events = item.occurrences.map(({ kind, occurredAt, actorId }, index) => {
		const credited = item.people.find((person) => person.id === actorId);
		const event = activityEvent(kind, occurredAt, credited, grammar);
		if (index === 0 && !event.actor && hasActivityName(item.latestActor)) {
			return { ...event, actor: { reference: item.latestActor } };
		}
		if (
			credited &&
			isAvailableReference(event.actor?.reference) &&
			personSource === event.actor.reference.origin.sourceKey
		) {
			event.person = { login: credited.login, source: personSource };
		}
		return event;
	});
	const cutoff = omitted > 0 ? events.at(-1)?.at : undefined;
	return {
		item,
		events: withReview(events, isVisibleReference(item.work?.reference) ? item.outcome : undefined),
		omitted,
		cutoff,
	};
}
