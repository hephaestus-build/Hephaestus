import { useQueryClient } from "@tanstack/react-query";
import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";

export function useRefreshOnboarding(workspaceSlug: string) {
	const client = useQueryClient();
	return async () =>
		client.invalidateQueries(getMemberOnboardingOptions({ path: { workspaceSlug } }));
}
