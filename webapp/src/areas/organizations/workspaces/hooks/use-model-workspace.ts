import { useQuery } from "@tanstack/react-query";
import { getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useModelWorkspace(workspaceSlug: string) {
	const options = getWorkspaceOptions({ path: { workspaceSlug } });
	const workspace = useQuery(options);
	useQueryReadRefusal(options.queryKey, workspace.isError, workspace.error);
	return workspace;
}
