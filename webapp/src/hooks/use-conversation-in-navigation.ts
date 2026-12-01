import { useQuery } from "@tanstack/react-query";
import { useLocation } from "@tanstack/react-router";

import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { isConversationOutOfReach } from "@/lib/conversation-availability";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * Whether the navigation offers Ask Hephaestus: to a member of the workspace that the app chrome
 * shows, whose setup puts a conversation within reach. Instance administration does not offer it, so
 * those pages do not read the member's setup. The sidebar and the command palette both ask here.
 */
export function useConversationInNavigation(): boolean {
	const { pathname } = useLocation();
	const { isAuthenticated } = useAuth();
	const { role, chromeWorkspaceSlug } = useWorkspaceAccess();
	const isMember = role !== undefined;
	// The saved choice belongs to the signed-in account.
	const onboarding = useQuery({
		...getMemberOnboardingOptions({ path: { workspaceSlug: chromeWorkspaceSlug ?? "" } }),
		enabled:
			!pathname.startsWith("/admin") && isAuthenticated && isMember && Boolean(chromeWorkspaceSlug),
	});
	return isMember && onboarding.data !== undefined && !isConversationOutOfReach(onboarding.data);
}
