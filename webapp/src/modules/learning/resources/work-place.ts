import type { LearningPlace } from "@/api/types.gen";

/** The parts of an item that its page opens from an address, as `-WorkItem` reads them. */
const PART = /^(?<type>at:[A-Z]+|file|frame|section|sticky|message|passage):(?<key>.+)$/u;
const ITEM = /^[1-9]\d{0,17}$/u;

const itemsPath = (workspaceSlug: string) => `/w/${encodeURIComponent(workspaceSlug)}/work/items/`;

/** The fragment that opens the part of an item, without `#`. */
export function placeHash({ partType, partKey }: LearningPlace): string | undefined {
	return partType === null || partKey === null
		? undefined
		: encodeURI(`${partType}:${partKey}`).replaceAll("#", "%23");
}

/** The place that an address of this workspace opens, or null for every other address. */
export function placeOf(
	address: string,
	workspaceSlug: string,
	origin: string,
): LearningPlace | null {
	const url = URL.parse(address.trim());
	const path = itemsPath(workspaceSlug);
	if (url?.origin !== origin || !url.pathname.startsWith(path)) {
		return null;
	}
	const itemId = url.pathname.slice(path.length);
	if (!ITEM.test(itemId)) {
		return null;
	}
	const part = PART.exec(decoded(url.hash.slice(1)))?.groups;
	return { itemId, partType: part?.type ?? null, partKey: part?.key ?? null };
}

export function addressOf(place: LearningPlace, workspaceSlug: string, origin: string): string {
	const hash = placeHash(place);
	return `${origin}${itemsPath(workspaceSlug)}${place.itemId}${hash === undefined ? "" : `#${hash}`}`;
}

function decoded(hash: string): string {
	try {
		return decodeURIComponent(hash);
	} catch {
		return "";
	}
}
