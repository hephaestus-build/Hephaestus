import type { QueryClient } from "@tanstack/react-query";

import { getWorkspaceOverviewOptions } from "@/api/@tanstack/react-query/getWorkspaceOverview.gen";
import { sectionIsOpen } from "@/components/patterns/page/section-fold-storage";
import { isScmProvider } from "@/lib/provider/provider-terms";
import { memberOnboardingGateOptions } from "@/runtime/auth/guard";

import { workspaceSetupChecks, workspaceSetupPreferenceKey } from "./workspace-setup-checks";

export async function workspaceSetupPending(
	client: QueryClient,
	workspaceSlug: string,
	reader: number | undefined,
	provider?: string,
) {
	if (
		!sectionIsOpen(
			workspaceSetupPreferenceKey(reader === undefined ? undefined : String(reader), workspaceSlug),
		)
	) {
		return false;
	}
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
