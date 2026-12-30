import type { ActivityWork, ProviderOrigin } from "@/api/types.gen";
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

/** Keep the server’s latest-change order across all sources. A cursor can follow a page with no visible items. */
export function activityWorkPage(
	items: readonly ActivityWork[],
	nextCursor?: string,
): WorkItemPage {
	const content: WorkItem[] = [];
	for (const activity of items) {
		const item = activityItem(activity);
		if (item) {
			content.push(item);
		}
	}
	return { content, nextCursor };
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
