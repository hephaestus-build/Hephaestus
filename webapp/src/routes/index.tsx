import { createFileRoute, redirect } from "@tanstack/react-router";

import { listWorkspacesOptions } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { LandingPage } from "@/components/site/landing/LandingPage";
import { defaultWorkspace } from "@/hooks/use-active-workspace";
import { useLoginNavigation } from "@/hooks/use-login-navigation";
import { pageHead } from "@/lib/page-title";
import { hasText } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";
import { consentIsPending, resolveCurrentUser } from "@/runtime/auth/guard";
import { NoWorkspaceContainer } from "./-NoWorkspaceContainer";

export const Route = createFileRoute("/")({
	head: pageHead("An open-source AI mentor for learning through real project work"),
	staticData: { surface: "bleed" },
	beforeLoad: async ({ context }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (!user) {
			return;
		}
		if (await consentIsPending(context.queryClient)) {
			throw redirect({
				to: "/consent",
				search: { returnTo: "/" },
				mask: { to: "/" },
			});
		}
		// A failed workspace query must not render the no-workspace state.
		const workspaces = await context.queryClient.query({
			...listWorkspacesOptions(),
			retry: false,
		});
		const workspaceSlug = defaultWorkspace(workspaces)?.workspaceSlug;
		if (hasText(workspaceSlug)) {
			throw redirect({ to: "/w/$workspaceSlug", params: { workspaceSlug }, replace: true });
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
