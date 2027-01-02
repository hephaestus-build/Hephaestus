import type {
	OwnItemReview,
	ReviewContext,
	WorkAcrossWorkspaces,
	WorkInWorkspace,
} from "~/api/types.gen";

/** One workspace's answer about a piece of work, as the server composes it from the workspace's own reads. */
export function inWorkspace(
	context: ReviewContext,
	parts: { displayName?: string; trace?: OwnItemReview; traceUnavailable?: boolean } = {},
): WorkInWorkspace {
	return {
		workspace: {
			slug: context.workspaceSlug,
			displayName: parts.displayName ?? `Workspace ${context.workspaceSlug}`,
		},
		context,
		...(parts.trace === undefined ? {} : { trace: parts.trace }),
		traceUnavailable: parts.traceUnavailable ?? false,
	};
}

export function workAnswer(...workspaces: WorkInWorkspace[]): WorkAcrossWorkspaces {
	return { workspaces, unavailable: [] };
}
