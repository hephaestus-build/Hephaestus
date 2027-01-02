import { useQuery } from "@tanstack/react-query";
import { workspaceListAvailableLlmModelsOptions } from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useAvailableModels(workspaceSlug: string) {
	const options = workspaceListAvailableLlmModelsOptions({ path: { workspaceSlug } });
	const models = useQuery(options);
	useQueryReadRefusal(options.queryKey, models.isError, models.error);
	return models;
}
