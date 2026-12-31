import type { ActivityWork, ProviderOrigin } from "@/api/types.gen";
import { byProvider } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import type { WorkItem, WorkItemPage } from "./work-reads";

export interface PersonWorkGroup {
	origin: ProviderOrigin;
	open: WorkItemPage;
	recent: WorkItemPage;
}

function activityItem(activity: ActivityWork): WorkItem | undefined {
	const { work } = activity;
	if (!work || !isAvailableReference(work.reference)) {
		return undefined;
	}
	const { reference } = work;
	const { origin } = reference;
	const itemId = activity.itemId ?? reference.itemId;
	return {
		// An activity group id is not an address. WorkRow links only a nonempty item id.
		id: itemId ?? "",
		reference: { ...reference, itemId },
		kind: reference.kind,
		tool: origin.provider,
		state: (reference.state?.code ?? work.state).toLowerCase(),
		draft: work.isDraft,
		openedAt: work.createdAt,
		lastEventAt: activity.lastOccurredAt,
		labels: [],
		people: [],
	};
}

/** One person’s loaded activity only. The cursor belongs to the whole read, not to any one source or state. */
export function personWorkGroups(items: readonly ActivityWork[]) {
	const groups = new Map<string, PersonWorkGroup>();
	for (const activity of items) {
		const item = activityItem(activity);
		if (!item) {
			continue;
		}
		const { origin } = item.reference;
		let group = groups.get(origin.sourceKey);
		if (!group) {
			group = { origin, open: { content: [] }, recent: { content: [] } };
			groups.set(origin.sourceKey, group);
		}
		const page = activity.work?.state === "OPEN" ? group.open : group.recent;
		page.content.push(item);
	}
	return [...groups.values()];
}

/** The source of each connection, with its server and a number where two would read the same. */
export function sourceLabels(origins: readonly ProviderOrigin[]) {
	return new Map(
		origins.map((origin) => {
			const tool = byProvider.get(origin.provider);
			const related = origins.filter((item) => item.provider === origin.provider);
			const peers = related.filter(
				(item) => item.host === origin.host && item.name === origin.name,
			);
			const ordinal = peers.findIndex((item) => item.sourceKey === origin.sourceKey) + 1;
			const base = related.length > 1 ? origin.name : (tool?.name ?? origin.name);
			return [
				origin.sourceKey,
				{
					provider: origin.provider,
					mark: tool?.mark,
					name: peers.length > 1 ? `${base} (${ordinal})` : base,
					server: related.length > 1 ? origin.host : undefined,
				},
			];
		}),
	);
}
