import type { ActivityWork, ProviderOrigin } from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";
import type { WorkItem, WorkItemPage } from "./work-reads";

export interface PersonWorkGroup {
	origin: ProviderOrigin;
	open: WorkItemPage;
	recent: WorkItemPage;
}

/** One person’s loaded activity only. The cursor belongs to the whole read, not to any one source or state. */
export function personWorkGroups(items: readonly ActivityWork[], asOf: Date) {
	const groups = new Map<string, PersonWorkGroup>();
	for (const activity of items) {
		const { work } = activity;
		if (!work || !isAvailableReference(work.reference)) {
			continue;
		}
		const { reference } = work;
		const { origin } = reference;
		let group = groups.get(origin.sourceKey);
		if (!group) {
			group = { origin, open: { asOf, content: [] }, recent: { asOf, content: [] } };
			groups.set(origin.sourceKey, group);
		}
		const itemId = activity.itemId ?? reference.itemId;
		const item: WorkItem = {
			// An activity group id is not an address. WorkRow links only a nonempty item id.
			id: itemId ?? "",
			reference: { ...reference, itemId },
			kind: reference.kind,
			tool: origin.provider,
			state: reference.state?.code.toLowerCase(),
			draft: work.isDraft,
			openedAt: work.createdAt,
			lastEventAt: activity.lastOccurredAt,
			labels: [],
			people: [],
		};
		const page = work.state === "OPEN" ? group.open : group.recent;
		page.content.push(item);
	}
	return [...groups.values()];
}
