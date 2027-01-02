import { createFileRoute, redirect } from "@tanstack/react-router";
import { memberships as membershipSources } from "@/domain/integrations/tool-navigation";

import { defaultWorkspace } from "@/app/access/use-active-workspace";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { hasText } from "@/lib/text";
import { useLoginNavigation } from "@/modules/accounts/signin/use-login-navigation";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { useAuth } from "@/runtime/auth/AuthContext";
import { consentIsPending, resolveCurrentUser } from "@/runtime/auth/guard";
import { LandingPage } from "@/site/landing/LandingPage";
import { NoWorkspaceContainer } from "./-NoWorkspaceContainer";

export const Route = createFileRoute("/")({
	head: pageHead("An open-source AI mentor for learning through real project work"),
	staticData: { surface: "bleed" },
	beforeLoad: async ({ context, location, search: { settings } }) => {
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
			...workspaceListOptions(),
			retry: false,
		});
		const workspaceSlug = defaultWorkspace(workspaces)?.workspaceSlug;
		if (hasText(workspaceSlug)) {
			throw redirect({
				to: "/w/$workspaceSlug",
				params: { workspaceSlug },
				// A link can ask for the settings or the feedback form.
				search: { settings },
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
			<NoWorkspaceContainer memberships={membershipSources} />
		</StandardPageSurface>
	) : (
		<LandingContainer />
	);
}

function LandingContainer() {
	const openLogin = useLoginNavigation();
	return <LandingPage onSignIn={openLogin} />;
}
