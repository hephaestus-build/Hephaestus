import { noop, QueryClient, QueryClientProvider, type DefaultOptions } from "@tanstack/react-query";
import {
	type AnyRouter,
	createMemoryHistory,
	createRootRoute,
	createRoute,
	createRouter,
	Outlet,
	RouterProvider,
} from "@tanstack/react-router";
import { act, render } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, expect, vi } from "vitest";

import { loadMoveToRepositoryDialog } from "@/areas/practices/admin/practices/LazyMoveToRepositoryDialog";
import { loadFeedbackMarkdown } from "@/areas/reviews/admin/practice-reviews/FeedbackBody";
import { loadFileCoverageTree } from "@/areas/reviews/admin/practice-reviews/ReviewLevel";
import { loadAskTeamQuestionForm } from "@/areas/workspaces/team-place/LazyAskTeamQuestionForm";
import { loadRecordTeamDecisionForm } from "@/areas/workspaces/team-place/LazyRecordTeamDecisionForm";
import { loadMarkdownRenderer } from "@/components/common/UntrustedMarkdown";
import { PageSkeleton } from "@/components/layout/PageSkeleton";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { loadPracticeRepositorySetting } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/-lazy-practice-repository-setting";
import { routeTree } from "@/routeTree.gen";
import { RouteAuthProvider } from "@/runtime/auth/RouteAuthProvider";
import { createReadQueryCache } from "@/runtime/tanstack-query/read-failure";

/**
 * Bounds route-code setup hooks and DOM queries. Load split modules with `loadRouteCode` before the
 * test starts.
 */
export const ROUTE_RENDER_WAIT = { timeout: 30_000 } as const;

// A route test is a journey of renders and requests, and each step may wait ROUTE_RENDER_WAIT.
// Vitest's 5 s default leaves such a journey little room on a slow runner. Every file that imports
// this harness gets one execution limit, with room for a full query wait after the other steps, so a
// query that never resolves fails with its own message. Vitest resets `vi.setConfig` after each
// file, so the other tests keep the default.
vi.setConfig({ testTimeout: 2 * ROUTE_RENDER_WAIT.timeout });

/**
 * The routers a test rendered. A navigation that a test starts and does not wait for still loads after
 * the test ends. `Transitioner` hands its commit to React, so a load that finishes once the file's
 * environment is gone rejects with "window is not defined", outside every test. After each test, the
 * hook below waits until these routers are idle, before Testing Library's cleanup unmounts the pages.
 * A load that does not settle fails the test that left it.
 *
 * Idle means no foreground load: background reloads and explicit preloads can still run.
 */
const rendered = new Set<AnyRouter>();

/**
 * How long the navigations that the test started may take, together, to settle after its last
 * assertion. A route that does not settle fails the test that started it. The hook's own timeout
 * leaves time for the per-router assertions and cleanup.
 */
const ROUTE_SETTLE_WAIT = ROUTE_RENDER_WAIT;
const SETTLE_HOOK_TIMEOUT = ROUTE_SETTLE_WAIT.timeout + 5000;

/** No router loads in the foreground. */
function allIdle(routers: readonly AnyRouter[]) {
	const loading = routers.find((router) => router.state.status !== "idle");
	if (loading !== undefined) {
		throw new Error(`still loading ${loading.state.location.href}`);
	}
}

// Registered after Testing Library's cleanup, so it runs before it. A file's own `afterEach` that
// unmounts runs earlier still, and then no load can settle.
afterEach(async () => {
	const routers = [...rendered];
	rendered.clear();
	// Testing Library's own waits do the same: React commits outside `act` without a warning. Their
	// wrapper also drains a zero-delay timer, which never runs on Vitest's fake timers.
	const actEnvironment: unknown = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
	Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", false);
	try {
		// `vi.waitFor` advances Vitest's fake timers; Testing Library's `waitFor` does not.
		await vi
			.waitFor(() => {
				allIdle(routers);
			}, ROUTE_SETTLE_WAIT)
			.catch(noop);
		for (const router of routers) {
			// A soft failure, so that the cleanup hooks after this one still run.
			// oxlint-disable-next-line vitest/no-standalone-expect -- This hook belongs to every test that renders a route.
			expect
				.soft(
					router.state.status,
					`The router is still loading ${router.state.location.href} after the test. Wait for the page it opens, or answer the requests the test holds.`,
				)
				.toBe("idle");
		}
	} finally {
		Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", actEnvironment);
	}
}, SETTLE_HOOK_TIMEOUT);

export function testQueryClient(queries: DefaultOptions["queries"] = {}): QueryClient {
	// A query that brings its own `retry`, as membership does, overrides `retry: false`, and then waits
	// the default backoff of 1 s and 2 s between attempts in real time. Without a delay, a test still
	// sees every retry the app makes, without the wait.
	return new QueryClient({
		queryCache: createReadQueryCache(),
		defaultOptions: {
			queries: { retry: false, retryDelay: 0, ...queries },
			mutations: { retry: false, retryDelay: 0 },
		},
	});
}

/**
 * Loads the code of every route that `paths` match, as `beforeAll(async () => loadRouteCode(...),
 * ROUTE_RENDER_WAIT.timeout)`. A route's first mount loads its split modules, and Vitest transforms
 * each one on that first import. Setup owns that transformation; each test owns the routing or
 * rendering behavior once the matched code is available.
 */
export async function loadRouteCode(...paths: string[]): Promise<void> {
	// These React.lazy modules load outside the router's split route chunks: the root layout mounts
	// the conversation panel, Get started, the restore notice and the shortcuts, any page that shows
	// Markdown mounts the renderers, Practice setup mounts the practice repository card and the
	// proposals, a review sheet mounts its files tree, a team's reviews mount the question and decision
	// forms, and a conversation mounts the support share dialog.
	await import("@/routes/-GlobalConversationPanel");
	await import("@/routes/-GetStartedOfferContainer");
	await import("@/routes/-RestoreNoticeContainer");
	await import("@/routes/-KeyboardShortcutsContainer");
	await import("@/routes/_authenticated/w/$workspaceSlug/admin/practices/-PracticeProposals");
	await import("@/areas/mentor/support-share/SupportShareDialog");
	await loadMarkdownRenderer();
	await loadFeedbackMarkdown();
	await loadFileCoverageTree();
	await loadPracticeRepositorySetting();
	await loadAskTeamQuestionForm();
	await loadRecordTeamDecisionForm();
	await loadMoveToRepositoryDialog();
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree,
		context: { queryClient: testQueryClient(), auth: undefined },
	});
	for (const path of paths) {
		const url = new URL(path, "http://localhost");
		const matches = router.matchRoutes(url.pathname, Object.fromEntries(url.searchParams));
		for (const match of matches) {
			await router.loadRouteChunk(router.routesById[match.routeId]);
		}
	}
}

export function renderRouteAtWithRouter(
	path: string | string[] | ReturnType<typeof createMemoryHistory>,
	queryClient: QueryClient = testQueryClient(),
) {
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree,
		history:
			typeof path === "string" || Array.isArray(path)
				? createMemoryHistory({ initialEntries: Array.isArray(path) ? path : [path] })
				: path,
		context: { queryClient, auth: undefined },
		// As `main.tsx` sets it, so a test sees what a slow navigation shows.
		defaultPendingComponent: PageSkeleton,
	});
	rendered.add(router);
	render(
		<QueryClientProvider client={queryClient}>
			<RouteAuthProvider history={router.history}>
				<RouterProvider router={router} />
			</RouteAuthProvider>
		</QueryClientProvider>,
	);
	return { queryClient, router };
}

export function renderRouteAt(path: string, queryClient: QueryClient = testQueryClient()) {
	return renderRouteAtWithRouter(path, queryClient).queryClient;
}

export async function renderWithRouter(node: ReactNode, initialPath: string) {
	const rootRoute = createRootRoute({
		component: () => (
			<>
				{node}
				<Outlet />
			</>
		),
	});
	const stubTree = rootRoute.addChildren([
		createRoute({ getParentRoute: () => rootRoute, path: "/", component: () => null }),
		createRoute({ getParentRoute: () => rootRoute, path: "$", component: () => null }),
	]);
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree: stubTree,
		history: createMemoryHistory({ initialEntries: [initialPath] }),
	});
	rendered.add(router);
	let result!: ReturnType<typeof render>;
	await act(async () => {
		result = render(<RouterProvider router={router} />);
		await router.load();
	});
	return { ...result, router };
}
