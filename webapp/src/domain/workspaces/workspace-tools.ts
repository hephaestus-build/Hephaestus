import { createContext, use } from "react";
import type { ActivityWord, Tool, WorkType } from "@/api/types.gen";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

/** The tools of a workspace as the reader may see them. The workspace layout reads them once for every page. */
export interface WorkspaceTools {
	/** Empty while the read is loading or failed. A refused read holds none; a failed refresh keeps them. */
	tools: readonly Tool[];
	state: RetainedReadState;
}

export const NO_WORKSPACE_TOOLS: WorkspaceTools = { tools: [], state: { status: "ready" } };

export const WorkspaceToolsContext = createContext(NO_WORKSPACE_TOOLS);

export function useWorkspaceTools() {
	return use(WorkspaceToolsContext);
}

/**
 * Whether the first import of a tool still runs, so its work and its counts can be missing. The
 * server also sends `importing` for each later update, which leaves nothing out: then `updatedAt` is there.
 */
export const isFirstImport = ({ importing, updatedAt }: Tool) =>
	importing === true && updatedAt === undefined;

/** The type of this kind, such as `github.pull_request`, and the tool that has it. */
export function workTypeOf(
	tools: readonly Tool[],
	kind: string,
): { tool: Tool; type: WorkType } | undefined {
	for (const tool of tools) {
		const type = tool.types.find((candidate) => candidate.kind === kind);
		if (type !== undefined) {
			return { tool, type };
		}
	}
	return undefined;
}

/** The tool's own words for an activity. */
export function activityWordOf(tool: Tool, code: string): ActivityWord | undefined {
	return tool.activities.find((word) => word.code === code);
}
