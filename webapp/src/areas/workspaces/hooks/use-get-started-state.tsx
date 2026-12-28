import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import {
	getMemberOnboardingOptions,
	getOwnPracticeProfileOverviewOptions,
	getWorkspaceSetupOptions,
} from "@/api/@tanstack/react-query.gen";
import { reviewFromOverview } from "@/areas/workspaces/onboarding/get-started-open";
import { getStartedState } from "@/areas/workspaces/onboarding/get-started-rows";
import type { GetStartedState } from "@/areas/workspaces/onboarding/GetStarted";
import { firstReviewContent } from "@/components/practice-vocabulary/first-review";
import { firstReviewLinks } from "@/components/practice-vocabulary/first-review-links";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { queryLoadState } from "@/lib/panel-state";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

/**
 * Get started for the reader in one workspace, from the member onboarding read, where practices are
 * on the Practice profile's overview, and for an admin the workspace's setup: the one model that the
 * sidebar button, the narrow entry and the Get started page show. `here` is the address the reader is
 * on, which the AI choice page and the example lead back to. It never reads the feedback cards,
 * because reading them delivers them.
 */
export function useGetStartedState(workspaceSlug: string, here: string): GetStartedState {
	const workspace = useActiveWorkspaceSlug().workspaces.find(
		(each) => each.workspaceSlug === workspaceSlug,
	);
	const practicesEnabled = workspace?.practicesEnabled === true;
	const workspaceName = workspace?.displayName ?? workspaceSlug;
	// From the reader's own membership: a read of an admin page would ask an admin for a passkey step-up.
	const membership = useQuery(workspaceMembershipQueryOptions(workspaceSlug));
	const isAdmin = membership.isSuccess && hasMinimumWorkspaceRole(membership.data.role, "ADMIN");
	const provider = workspace?.providerType;
	// The workspace layout holds this read already.
	const onboarding = useQuery(getMemberOnboardingOptions({ path: { workspaceSlug } }));
	// No poll of its own: the Practice profile polls the same read, and the list follows it there.
	const overview = useQuery({
		...getOwnPracticeProfileOverviewOptions({ path: { workspaceSlug } }),
		enabled: practicesEnabled,
	});
	const setup = useQuery({
		...getWorkspaceSetupOptions({ path: { workspaceSlug } }),
		enabled: isAdmin,
	});
	const readiness = overview.data?.reviewReadiness ?? null;
	const facts = overview.data === undefined ? undefined : reviewFromOverview(overview.data);
	// The overview leaves out of `activeReview` a review that already recorded a result about the
	// reader; while that review still runs, it is the one under way.
	const underWay =
		overview.data?.activeReview ??
		(facts?.latest === "running" ? (overview.data?.latestReview ?? undefined) : undefined);
	return getStartedState({
		workspaceName,
		isAdmin,
		onboarding: { state: queryLoadState(onboarding), data: onboarding.data },
		workspaceSetup: isAdmin
			? { state: queryLoadState(setup), open: setup.data?.open, sources: setup.data?.sources }
			: undefined,
		review: practicesEnabled
			? {
					state: queryLoadState(overview),
					facts,
					content:
						readiness === null
							? undefined
							: firstReviewContent(
									{
										workspaceName,
										readiness,
										activeReview: underWay,
										finishedWithoutObservations:
											overview.data?.finishedWithoutObservations ?? undefined,
										reviewed: false,
										...firstReviewLinks({ workspaceSlug, isAdmin, returnTo: here }),
									},
									provider,
								),
				}
			: undefined,
		links: {
			setup: (
				<Link
					to="/w/$workspaceSlug/onboarding"
					params={{ workspaceSlug }}
					search={{ returnTo: here }}
				/>
			),
			requestReview: (
				<Link to="/w/$workspaceSlug/work" params={{ workspaceSlug }} search={{ view: "yours" }} />
			),
			example: practicesEnabled ? (
				<Link
					to="/w/$workspaceSlug/example"
					params={{ workspaceSlug }}
					search={{ returnTo: here }}
				/>
			) : undefined,
			conversation: <Link to="/w/$workspaceSlug/conversation" params={{ workspaceSlug }} />,
			...(isAdmin
				? {
						adminSetup: <Link to="/w/$workspaceSlug/overview" params={{ workspaceSlug }} />,
						adminIntegration: (providerType: string) =>
							adminIntegrationLink(workspaceSlug, providerType),
					}
				: {}),
		},
	});
}

/** Where an admin repairs a required integration: its own page, or member onboarding for one that is gone. */
function adminIntegrationLink(workspaceSlug: string, providerType: string) {
	switch (providerType) {
		case "SLACK": {
			return <Link to="/w/$workspaceSlug/admin/integrations/slack" params={{ workspaceSlug }} />;
		}
		case "OUTLINE": {
			return <Link to="/w/$workspaceSlug/admin/integrations/outline" params={{ workspaceSlug }} />;
		}
		default: {
			return <Link to="/w/$workspaceSlug/admin/onboarding" params={{ workspaceSlug }} />;
		}
	}
}
