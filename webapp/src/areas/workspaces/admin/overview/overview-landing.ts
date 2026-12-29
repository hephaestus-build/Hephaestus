import type { QueryClient } from "@tanstack/react-query";

import { getWorkspaceOverviewOptions } from "@/api/@tanstack/react-query/getWorkspaceOverview.gen";
import { sectionIsOpen } from "@/components/patterns/page/section-fold-storage";
import { memberOnboardingGateOptions } from "@/runtime/auth/guard";

import { workspaceSetupPreferenceKey } from "./workspace-setup-preference";

export async function workspaceSetupPending(
	client: QueryClient,
	workspaceSlug: string,
	reader?: number,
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
	return overview?.firstReviewAvailable === false;
}
