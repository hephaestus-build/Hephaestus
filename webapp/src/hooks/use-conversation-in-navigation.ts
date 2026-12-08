import { type QueryFunctionContext, useQuery } from "@tanstack/react-query";
import { useLocation } from "@tanstack/react-router";

import {
	getMemberOnboardingOptions,
	getPersonalConversationQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { conversationNotice, isConversationOutOfReach } from "@/lib/conversation-availability";
import { PERSONAL_PLACE } from "@/lib/conversation-place";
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
	return isMember ? onboarding.data : undefined;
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

/**
 * Whether Hephaestus answers this member now, in the workspace that the app chrome shows. A member
 * who chose No AI or has not chosen yet gets no answer, so nothing offers to send them a question.
 */
export function useConversationAnswers(): boolean {
	const setup = useMemberSetup();
	return setup !== undefined && conversationNotice(setup) === undefined;
}

/**
 * The read that `/ask` makes, under the same key. The header renders on every page, so the conversation
 * cache loads on demand and stays out of the chunk that every page loads.
 */
async function readPersonalConversation(context: QueryFunctionContext) {
	const { readConversation } = await import("@/hooks/conversation-cache");
	return readConversation(PERSONAL_PLACE)(context);
}

/**
 * The person's own place, as the navigation offers it: `offered` when the server takes their questions
 * there or they already have a conversation there to read and delete, and `canAsk` when a question can
 * go there. The account menu, the command palette and a question asked with no workspace all ask here.
 * Neither holds while the conversation is unread or its read fails, so an entry never shows and then
 * goes; `/ask` stays reachable by link.
 */
export function usePersonalConversationInNavigation() {
	const { isAuthenticated, isLoading } = useAuth();
	const { data } = useQuery({
		queryKey: getPersonalConversationQueryKey(),
		queryFn: readPersonalConversation,
		enabled: isAuthenticated && !isLoading,
		select: ({ canAsk, id }) => ({ canAsk, offered: canAsk || id !== undefined }),
	});
	return { offered: data?.offered === true, canAsk: data?.canAsk === true };
}
