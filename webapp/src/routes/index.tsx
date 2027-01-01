import { createFileRoute, redirect } from "@tanstack/react-router";

import { listWorkspacesOptions } from "@/api/@tanstack/react-query.gen";
import { useLoginNavigation } from "@/areas/accounts/hooks/use-login-navigation";
import { LandingPage } from "@/areas/operations/installation/site/landing/LandingPage";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { defaultWorkspace } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";
import { hasText } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";
import { consentIsPending, resolveCurrentUser } from "@/runtime/auth/guard";
import { NoWorkspaceContainer } from "./-NoWorkspaceContainer";

export const Route = createFileRoute("/")({
	head: pageHead("An open-source AI mentor for learning through real project work"),
	staticData: { surface: "bleed" },
	beforeLoad: async ({ context, location, search: { settings, sendFeedback } }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (!user || user.organizationSuspended === true) {
			return;
		}
		if (await consentIsPending(context.queryClient)) {
			throw redirect({
				to: "/consent",
				search: { returnTo: location.href },
				mask: { to: location.pathname, search: location.search, hash: location.hash },
			});
		}
		// A failed workspace query must not render the no-workspace state.
		const workspaces = await context.queryClient.query({
			...listWorkspacesOptions(),
			retry: false,
		});
		const workspaceSlug = defaultWorkspace(workspaces)?.workspaceSlug;
		if (hasText(workspaceSlug)) {
			throw redirect({
				to: "/w/$workspaceSlug",
				params: { workspaceSlug },
				// A link can ask for the settings or the feedback form.
				search: { settings, sendFeedback },
				replace: true,
			});
		}
	},
	component: IndexPage,
});

function IndexPage() {
	const { isAuthenticated } = useAuth();
	return isAuthenticated ? (
		<StandardPageSurface className="h-full">
			<NoWorkspaceContainer />
		</StandardPageSurface>
	) : (
		<LandingContainer />
	);
}

function LandingContainer() {
	const openLogin = useLoginNavigation();
	return <LandingPage onSignIn={openLogin} />;
}
