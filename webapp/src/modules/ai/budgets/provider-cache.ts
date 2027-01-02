import {
	workspaceListAvailableLlmModelsQueryKey,
	workspaceListLlmConnectionsQueryKey,
	workspaceListLlmModelsQueryKey,
} from "@/api/@tanstack/react-query.gen";

export function providerKeys(path: { workspaceSlug: string }) {
	return {
		available: workspaceListAvailableLlmModelsQueryKey({ path }),
		models: workspaceListLlmModelsQueryKey({ path }),
		connections: workspaceListLlmConnectionsQueryKey({ path }),
	};
}
