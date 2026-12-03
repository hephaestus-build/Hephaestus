import { createFileRoute, Outlet, redirect } from "@tanstack/react-router";

import { PageSkeleton } from "@/components/layout/PageSkeleton";
import { useBrowserAssistantGrant } from "@/lib/page-tools/browser-grant";
import { browserHasModelContext } from "@/lib/page-tools/model-context";
import { useAuth } from "@/runtime/auth/AuthContext";
import { consentIsPending, resolveCurrentUser, startGateReads } from "@/runtime/auth/guard";
import { holdReturnFragment, takeReturnFragment } from "@/runtime/auth/return-fragment";
import { useFeatureFlags } from "@/runtime/feature-flags/hooks";

import { BrowserPageTools } from "./_authenticated/-BrowserPageTools";

export const Route = createFileRoute("/_authenticated")({
	beforeLoad: async ({ context, location, matches, preload }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (!user) {
			// The sign-in page and the server see the path only; a fragment can hold a secret. A preload
			// leaves for nowhere, so it holds nothing.
			throw redirect({
				to: "/login",
				search: {
					returnTo: preload
						? `${location.pathname}${location.searchStr}`
						: holdReturnFragment(location.href),
				},
			});
		}
		// Sign-in returned the browser to the path; the fragment waited in this tab. Any other arrival,
		// including one with a fragment of its own, drops a held fragment unused.
		const fragment = preload ? undefined : takeReturnFragment(location.href);
		if (fragment !== undefined) {
			throw redirect({ href: `${location.href}#${fragment}`, replace: true });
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
	const { flags } = useFeatureFlags();
	const granted = useBrowserAssistantGrant(useAuth().getUserId());
	if (flags?.PAGE_TOOLS !== true || !granted || !browserHasModelContext()) {
		return null;
	}
	return <BrowserPageTools />;
}
