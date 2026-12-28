import { queryOptions } from "@tanstack/react-query";
import { listMyHomeFeedbackQueryKey } from "@/api/@tanstack/react-query.gen";
import { listMyHomeFeedback } from "@/api/sdk.gen";
import type { HomeFeedback, HomeWorkspace } from "@/api/types.gen";

export interface HomeFeedbackRead {
	feedback: HomeFeedback[];
	unavailable: HomeWorkspace[];
}

export function homeFeedbackOptions() {
	return queryOptions({
		queryKey: listMyHomeFeedbackQueryKey(),
		queryFn: async ({ signal }): Promise<HomeFeedbackRead> => {
			const feedback: HomeFeedback[] = [];
			const unavailable = new Map<string, HomeWorkspace>();
			let cursor: string | undefined;
			do {
				const { data } = await listMyHomeFeedback({
					query: { size: 100, cursor },
					signal,
					throwOnError: true,
				});
				feedback.push(...data.page.content);
				for (const workspace of data.unavailable) {
					unavailable.set(workspace.slug, workspace);
				}
				cursor = data.page.nextCursor ?? undefined;
			} while (cursor !== undefined);
			// Each page checked access in its own snapshot. An unavailable workspace might hold an
			// earlier page, so use the same partial-result behavior for every row of that workspace.
			return {
				feedback: feedback.filter(({ workspace }) => !unavailable.has(workspace.slug)),
				unavailable: [...unavailable.values()],
			};
		},
	});
}
