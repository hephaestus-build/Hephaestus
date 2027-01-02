import type { ScopeWords, WorkSource } from "@/api/types.gen";
import type { ProviderReference } from "@/domain/items/item-reference";
import { refText } from "@/domain/items/ladder";
import { isRemovedReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import { workSourceSettings } from "./setup";

export function workSourceSetup(
	source?: WorkSource,
	peers?: readonly ProviderReference[],
	scope?: ScopeWords,
): {
	status: "to-do" | "done" | "in-progress";
	summary: string;
} {
	if (source === undefined) {
		return { status: "to-do", summary: "Connect a tool in Integrations." };
	}
	const { reference } = source;
	if (!isVisibleReference(reference)) {
		return { status: "to-do", summary: "Check the unavailable connection in Integrations." };
	}
	const name = refText(reference, "named", undefined, peers);
	if (isRemovedReference(reference) || !source.active || !source.usable) {
		return { status: "to-do", summary: `Reconnect ${name} to resume syncing work.` };
	}
	if (source.failed) {
		return { status: "to-do", summary: `Check the sync error in ${name} settings.` };
	}
	if (source.ready) {
		return { status: "done", summary: `${name} is ready for reviews.` };
	}
	if (source.selected) {
		return { status: "in-progress", summary: `Syncing work from ${name} for the first time.` };
	}
	const { select } = workSourceSettings(reference.origin.provider, scope);
	return {
		status: "to-do",
		summary: select?.(name) ?? `Choose work from ${name} to review in Integrations.`,
	};
}
