import { useQuery } from "@tanstack/react-query";

import { getFigmaFileOptions } from "@/api/@tanstack/react-query.gen";
import type { FigmaFilePage } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface FilePart {
	path: { workspaceSlug: string; itemId: string };
	/** The file as its page opened it. It already holds the nodes of the current version. */
	file: FigmaFilePage;
	tab: "design" | "comments" | "versions";
	node?: string;
	version?: string;
}

/** Reads what one tab of a file shows. `nodes` are those of the version that the address names. */
export function useFilePart({ path, file, tab, node, version }: FilePart) {
	const initial = tab === "design" && node === undefined;
	const options = getFigmaFileOptions({
		path,
		query: {
			design: { partType: "node", partKey: node, version: version ?? file.work.revision },
			comments: { partType: "comment" },
			versions: { versions: true },
		}[tab],
	});
	const query = useQuery({ ...options, enabled: !initial, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return {
		nodes: version !== undefined && version !== file.work.revision ? query.data?.parts : file.parts,
		state: initial
			? { status: "ready" as const, parts: file.parts, gap: file.gap }
			: panelState(query, (page) => ({
					status: "ready" as const,
					parts: page.parts,
					versions: page.versions,
					image: page.image,
					gap: page.gap,
				})),
	};
}
