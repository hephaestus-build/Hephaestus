import { createFileRoute, redirect } from "@tanstack/react-router";

import { isConversationOutOfReach } from "@/lib/conversation-availability";
import { memberSetupOptions } from "@/modules/organizations/membership/member-setup-cache";

/**
 * The address of a workspace opens Mentoring: the conversation with Hephaestus, or the person's
 * feedback where they cannot have a conversation or chose No AI. A person who chose No AI can still
 * open the conversation from its tab, and the workspace does not greet them with a refusal.
 * It opens their work where the workspace reviews no practices either, and when the gate could not
 * read the workspace list or the member's setup.
 * The search travels along, since the app chrome reads its own parameters from the page that opens.
 */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/")({
	beforeLoad: async ({ context, params, location }) => {
		const { workspace, queryClient } = context;
		// Usually a cache hit, since the workspace gate read it on the way in.
		const setup =
			workspace &&
			(await queryClient
				.query({
					...memberSetupOptions(params.workspaceSlug),
					staleTime: "static",
					retry: false,
				})
				.catch(() => undefined));
		if (setup === undefined) {
			throw redirect({
				to: "/w/$workspaceSlug/work",
				params,
				search: { ...location.search, view: "yours" },
				replace: true,
			});
		}
		// The saved choice, not the refusal: the server names one reason only, and a stop or a missing
		// runtime comes before the choice.
		if (isConversationOutOfReach(setup) || setup.aiChoice === "NO_AI") {
			throw redirect(
				workspace?.practicesEnabled === true
					? { to: "/w/$workspaceSlug/feedback", params, search: location.search, replace: true }
					: {
							to: "/w/$workspaceSlug/work",
							params,
							search: { ...location.search, view: "yours" },
							replace: true,
						},
			);
		}
		throw redirect({
			to: "/w/$workspaceSlug/conversation",
			params,
			search: location.search,
			replace: true,
		});
	},
});
