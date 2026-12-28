import type { QueryClient } from "@tanstack/react-query";

import { getWorkspaceOverviewOptions } from "@/api/@tanstack/react-query/getWorkspaceOverview.gen";
import { isScmProvider } from "@/lib/provider/provider-terms";
import { memberOnboardingGateOptions } from "@/runtime/auth/guard";

import { workspaceSetupChecks } from "./workspace-setup-checks";

export async function workspaceSetupPending(
	client: QueryClient,
	workspaceSlug: string,
	provider?: string,
) {
	const onboarding = await client
		.query(memberOnboardingGateOptions(workspaceSlug))
		.catch(() => undefined);
	if (onboarding?.needsSetup !== false) {
		return false;
	}
	const overview = await client
		.query({
			...getWorkspaceOverviewOptions({ path: { workspaceSlug } }),
			retry: false,
		})
		.catch(() => undefined);
	return (
		(isScmProvider(provider) && overview?.reviews?.sourceReady === false) ||
		Object.values(workspaceSetupChecks(overview)).includes(false)
	);
}
