import type { Query } from "@tanstack/react-query";

import environment from "@/environment";
import { isRecord } from "@/lib/is-record";
import { queryOperationId } from "@/lib/query-operation-id";

/**
 * Where a person's conversation with Hephaestus lives: a workspace's conversation, or their own
 * place, which needs no workspace. Both take the same messages and turns; the person's own place
 * has no threads, no read marker and no Share with support in 1.0.
 */
export type ConversationPlace = { kind: "workspace"; workspaceSlug: string } | { kind: "personal" };

export const PERSONAL_PLACE: ConversationPlace = { kind: "personal" };

const workspacePlaces = new Map<string, ConversationPlace>();

/**
 * One place object per workspace, so a place in an effect's dependencies changes only when the
 * workspace does.
 */
export function workspacePlace(workspaceSlug: string): ConversationPlace {
	let place = workspacePlaces.get(workspaceSlug);
	if (place === undefined) {
		place = { kind: "workspace", workspaceSlug };
		workspacePlaces.set(workspaceSlug, place);
	}
	return place;
}

/** One string per place, for the maps and mutation keys that hold one place's work apart. */
export function placeId(place: ConversationPlace): string {
	return place.kind === "workspace" ? `workspace:${place.workspaceSlug}` : "personal";
}

/** The workspace whose conversation this is, for links to its work; none for the person's own place. */
export function workspaceOf(place: ConversationPlace): string | undefined {
	return place.kind === "workspace" ? place.workspaceSlug : undefined;
}

export function conversationEventsUrl(place: ConversationPlace): string {
	return place.kind === "workspace"
		? `${environment.serverUrl}/workspaces/${place.workspaceSlug}/conversation/events`
		: `${environment.serverUrl}/user/conversation/events`;
}

/**
 * A cached read of one of `operationIds` in this place, whatever its query params. A workspace read
 * names its workspace in the path; the person's own reads have no path, and their operation ids are
 * their own.
 */
export function isPlaceRead(place: ConversationPlace, operationIds: ReadonlySet<string>) {
	return ({ queryKey }: Pick<Query, "queryKey">) => {
		const id = queryOperationId(queryKey);
		if (id === undefined || !operationIds.has(id)) {
			return false;
		}
		const [key] = queryKey;
		const path = isRecord(key) && isRecord(key.path) ? key.path : undefined;
		return place.kind === "workspace"
			? path?.workspaceSlug === place.workspaceSlug
			: path === undefined;
	};
}
