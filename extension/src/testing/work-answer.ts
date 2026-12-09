import type {
	DeliveredWorkFeedback,
	OffsetPageDtoResultList,
	OwnItemTrace,
	ReviewContext,
	WorkAcrossWorkspaces,
	WorkInWorkspace,
} from "~/api/types.gen";

const EMPTY_RESULTS: OffsetPageDtoResultList = {
	content: [],
	page: 0,
	size: 25,
	totalElements: 0,
	totalPages: 0,
};

/** One workspace's answer about a piece of work, as the server composes it from the workspace's own reads. */
export function inWorkspace(
	context: ReviewContext,
	parts: {
		displayName?: string;
		trace?: OwnItemTrace;
		feedback?: DeliveredWorkFeedback;
		results?: OffsetPageDtoResultList;
	} = {},
): WorkInWorkspace {
	return {
		workspace: {
			slug: context.workspaceSlug,
			displayName: parts.displayName ?? `Workspace ${context.workspaceSlug}`,
		},
		context,
		trace: parts.trace,
		feedback: parts.feedback ?? { item: context.item, feedback: [] },
		results: parts.results ?? EMPTY_RESULTS,
	};
}

export function workAnswer(...workspaces: WorkInWorkspace[]): WorkAcrossWorkspaces {
	return { workspaces };
}
