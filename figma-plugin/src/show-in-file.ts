import type { ShowResult } from "./messages.ts";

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
