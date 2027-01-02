import { useQuery } from "@tanstack/react-query";
import { adminListWorkspacesOptions } from "@/api/@tanstack/react-query.gen";

export function useModelWorkspaces() {
	return useQuery(adminListWorkspacesOptions());
}
