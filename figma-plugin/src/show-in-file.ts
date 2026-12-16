import type { ShowResult } from "./messages.ts";

interface FileNode {
	readonly id: string;
	readonly parent: FileNode | null;
	readonly removed: boolean;
	readonly visible?: boolean;
	readonly sectionContentsHidden?: boolean;
}

export function isVisibleOnPage(node: FileNode, pageId: string): boolean {
	for (let current: FileNode | null = node; current; current = current.parent) {
		if (current.removed || current.visible === false) {
			return false;
		}
		// FigJam keeps the section itself visible when its contents are hidden.
		if (current !== node && current.sectionContentsHidden === true) {
			return false;
		}
		if (current.id === pageId) {
			return true;
		}
	}
	return false;
}

/** A slow lookup must not move the viewport after the member chose a different finding. */
export function createShowInFile<T>(
	lookup: (id: string) => Promise<T | null>,
	available: (node: T) => boolean,
	selectAndZoom: (nodes: T[]) => void,
) {
	let latest = 0;
	return async (ids: string[]): Promise<ShowResult> => {
		latest += 1;
		const request = latest;
		try {
			const matches = await Promise.all(ids.map(lookup));
			const nodes = matches.filter((node) => node !== null).filter(available);
			if (nodes.length === 0) {
				return "missing";
			}
			if (request !== latest) {
				return "cancelled";
			}
			selectAndZoom(nodes);
			return nodes.length === ids.length ? "shown" : "partial";
		} catch {
			return "failed";
		}
	};
}
