import { useQueries } from "@tanstack/react-query";

import { calibrationWorkflow } from "@/api/sdk.gen";

/** The published workflow version that each run followed. A published version does not change. */
export function useWorkflowVersions(
	workspaceSlug: string,
	runs: readonly { workflow?: string; version?: string }[],
	enabled: boolean,
) {
	return useQueries({
		queries: runs.map(({ workflow, version }) => ({
			// oxlint-disable-next-line hephaestus/no-manual-query-key -- The read of a workflow version is a POST. The generator gives it a mutation and no key.
			queryKey: ["workflow-version", workspaceSlug, workflow, version],
			enabled: enabled && workflow !== undefined && version !== undefined,
			staleTime: Infinity,
			retry: false,
			queryFn: async ({ signal }: { signal: AbortSignal }) => {
				const { data } = await calibrationWorkflow({
					path: { workspaceSlug },
					body: { workflow: workflow ?? "", version: version ?? "" },
					signal,
					throwOnError: true,
				});
				return data;
			},
		})),
	});
}
