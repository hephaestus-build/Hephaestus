import { createFileRoute, Outlet, redirect } from "@tanstack/react-router";

import { startGateReads } from "@/app/access/workspace-gate";
import { PageSkeleton } from "@/components/patterns/page/PageSkeleton";
import environment from "@/environment";
import { useBrowserAssistantGrant } from "@/lib/page-tools/browser-grant";
import { browserHasModelContext } from "@/lib/page-tools/model-context";
import { useAuth } from "@/runtime/auth/AuthContext";
import { consentIsPending, resolveCurrentUser } from "@/runtime/auth/guard";

import { BrowserPageTools } from "./_authenticated/-BrowserPageTools";

export const Route = createFileRoute("/_authenticated")({
	beforeLoad: async ({ context, location, matches }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (!user) {
			throw redirect({
				to: "/login",
				search: { returnTo: location.href },
			});
		}
		if (user.organizationSuspended === true) {
			throw redirect({ to: "/", replace: true });
		}
		if (await consentIsPending(context.queryClient)) {
			throw redirect({
				to: "/consent",
				search: { returnTo: location.href },
				mask: { to: location.pathname, search: location.search, hash: location.hash },
			});
		}
		const workspaceSlug = matches.find(
			(match) => match.routeId === "/_authenticated/w/$workspaceSlug",
		)?.params.workspaceSlug;
		startGateReads(
			context.queryClient,
			workspaceSlug === undefined
				? undefined
				: { slug: workspaceSlug, pathname: location.pathname },
		);
	},
	pendingComponent: PageSkeleton,
	component: AuthenticatedLayout,
});

function AuthenticatedLayout() {
	return (
		<>
			<Outlet />
			<BrowserPageToolsGate />
		</>
	);
}

/**
 * The page tools register only while `PAGE_TOOLS` is on, the person's grant for this browser holds
 * and the browser has WebMCP. Turning the grant off, also in another tab, unmounts them at once.
 */
function BrowserPageToolsGate() {
	const granted = useBrowserAssistantGrant(useAuth().getUserId());
	if (!environment.pageTools || !granted || !browserHasModelContext()) {
		return null;
	}
	return <BrowserPageTools />;
}
