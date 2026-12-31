import type { UserInfo, VisibleReference } from "@/api/types.gen";
import type { Glyph } from "@/integrations/define-integration";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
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
