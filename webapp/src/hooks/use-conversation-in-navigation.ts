import { useQuery } from "@tanstack/react-query";
import { useLocation } from "@tanstack/react-router";

import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { conversationNotice, isConversationOutOfReach } from "@/lib/conversation-availability";
import { useAuth } from "@/runtime/auth/AuthContext";

/** The member's setup in the workspace that the app chrome shows, if they are a member there. */
function useMemberSetup() {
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
	return isAuthenticated && isMember && onboarding.isSuccess ? onboarding.data : undefined;
}

/**
 * Whether the navigation offers Ask Hephaestus: to a member of the workspace that the app chrome
 * shows, whose setup puts a conversation within reach. Instance administration does not offer it, so
 * those pages do not read the member's setup. The sidebar and the command palette both ask here.
 */
export function useConversationInNavigation(): boolean {
	const setup = useMemberSetup();
	return setup !== undefined && !isConversationOutOfReach(setup);
}

/** Whether this member chose No AI. Mentoring then opens on Feedback, and the conversation stays a tab. */
export function useChoseNoAi(): boolean {
	return useMemberSetup()?.conversationRefusal === "NO_AI";
}

/**
 * Whether Hephaestus answers this member now, in the workspace that the app chrome shows. A member
 * who chose No AI or has not chosen yet gets no answer, so nothing offers to send them a question.
 */
export function useConversationAnswers(): boolean {
	const setup = useMemberSetup();
	return setup !== undefined && conversationNotice(setup) === undefined;
}
