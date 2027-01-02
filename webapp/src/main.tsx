import { createRouter, RouterProvider } from "@tanstack/react-router";
import { StrictMode } from "react";
import ReactDOM from "react-dom/client";

import { client } from "@/api/client.gen";
import { installEarlyRouteCode } from "@/app/route-code";
import { PageSkeleton } from "@/components/patterns/page/PageSkeleton";
import { RouteError } from "@/components/patterns/status/RouteError";
import { installLoginProviders } from "@/domain/accounts/login";
import { loginDeclarations } from "@/domain/integrations/login";
import environment from "@/environment";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { usePublicExamplePath } from "@/lib/use-public-example-path";
import { installPageIdle } from "@/runtime/page-idle";
import { installPreloadErrorReload } from "@/runtime/preload-error";
import { nameResponseStatus } from "@/runtime/response-status";
import { useUpdateNotice } from "@/runtime/use-update-notice";

import "./styles.css";
// oxlint-disable-next-line import/no-unassigned-import -- Most pages draw a table. With the first load, no page fetches it again.
import "@/components/ui/table";

import { applyStateChangingHeaders } from "@/runtime/auth/auth-client";
import { useAuth } from "@/runtime/auth/AuthContext";
import { registerTabUnmount } from "@/runtime/auth/guard";
import { installPasskeyChallenge } from "@/runtime/auth/passkey-challenge";
import { RouteAuthProvider } from "@/runtime/auth/RouteAuthProvider";
import { handlePossibleSessionExpiry } from "@/runtime/auth/session-expiry";
import { SessionKeepAlive } from "@/runtime/auth/use-session-keep-alive";
import {
	installBrowserFaults,
	reportFailedRequests,
	rootErrorHandlers,
} from "@/runtime/browser-faults";
import { TanstackDevtools } from "@/runtime/devtools/TanstackDevtools";
import { ThemeProvider } from "@/runtime/theme/ThemeContext";
import { reportVisitVitals } from "@/runtime/web-vitals";

import { routeTree } from "./routeTree.gen";
import * as TanstackQuery from "./runtime/tanstack-query/root-provider";

// No global timeout: aborting a request does not cancel a server-side mutation.
client.setConfig({
	baseUrl: environment.serverUrl,
	// A development run can serve the web app on another origin than the API.
	credentials: "include",
});

client.interceptors.request.use(applyStateChangingHeaders);

installLoginProviders(loginDeclarations);

const router = createRouter({
	...ROUTER_SEARCH,
	routeTree,
	context: {
		...TanstackQuery.getContext(),
		auth: undefined,
	},
	defaultPreload: "intent",
	scrollRestoration: true,
	// Without reduced motion, `index.html` makes the root `scroll-smooth`, so an unspecified behaviour
	// resolves to `auto` and CSSOM-View makes every restore an *animated* scroll — one that a second
	// write can abort halfway.
	scrollRestorationBehavior: "instant",
	defaultStructuralSharing: true,
	defaultPreloadStaleTime: 0,
	defaultErrorComponent: RouteError,
	// A route renders nothing of its own while it loads, so without a default a slow navigation keeps
	// the previous page on screen under the new address. After `defaultPendingMs` the page area shows
	// a skeleton instead, and the layout around it stays.
	defaultPendingComponent: PageSkeleton,
});

const faults = installBrowserFaults(router);
reportFailedRequests(client, faults);
nameResponseStatus(client);
installPasskeyChallenge(router);
reportVisitVitals(router);
installPreloadErrorReload(router, faults);
installEarlyRouteCode(router);
installPageIdle(router, TanstackQuery.getContext().queryClient);

client.interceptors.response.use((response) => {
	void handlePossibleSessionExpiry(response, TanstackQuery.getContext().queryClient);
	return response;
});

declare module "@tanstack/react-router" {
	interface Register {
		router: typeof router;
	}
}

function WrappedRouterProvider({ publicExample }: { publicExample: boolean }) {
	useUpdateNotice(!publicExample);
	const auth = useAuth();
	return <RouterProvider router={router} context={{ ...TanstackQuery.getContext(), auth }} />;
}

function Root() {
	const publicExample = usePublicExamplePath(router.history);
	return (
		<TanstackQuery.Provider>
			<RouteAuthProvider history={router.history}>
				{!publicExample && <SessionKeepAlive />}
				<ThemeProvider>
					<WrappedRouterProvider publicExample={publicExample} />
					<TanstackDevtools router={router} />
				</ThemeProvider>
			</RouteAuthProvider>
		</TanstackQuery.Provider>
	);
}

const rootElement = document.querySelector("#app");
if (rootElement && !rootElement.innerHTML) {
	const root = ReactDOM.createRoot(rootElement, rootErrorHandlers(faults));
	registerTabUnmount(TanstackQuery.getContext().queryClient, () => root.unmount());
	root.render(
		<StrictMode>
			<Root />
		</StrictMode>,
	);
}
