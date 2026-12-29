import type { ScopeWords, WorkSource } from "@/api/types.gen";
import { refText } from "@/integrations/items/sentence";
import { workSourceSettings } from "@/integrations/setup";
import {
	isRemovedReference,
	isVisibleReference,
	type ProviderReference,
} from "@/lib/item-reference";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";

const detailRoutes = new Map(Object.entries(DETAIL_ROUTE));

export function integrationRoute(reference?: ProviderReference) {
	return reference === undefined || !isVisibleReference(reference)
		? undefined
		: detailRoutes.get(reference.origin.provider);
}

export function workSourceSetup(
	source?: WorkSource,
	peers?: readonly ProviderReference[],
	scope?: ScopeWords,
): {
	status: "to-do" | "done" | "in-progress";
	summary: string;
} {
	if (source === undefined) {
		return { status: "to-do", summary: "Connect a source of work in Integrations." };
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
