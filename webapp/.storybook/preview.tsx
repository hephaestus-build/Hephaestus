import { withThemeByClassName, withThemeFromJSXProvider } from "@storybook/addon-themes";
import type { Decorator, Preview } from "@storybook/react-vite";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
	createMemoryHistory,
	createRootRoute,
	createRouter,
	RouterProvider,
} from "@tanstack/react-router";
import { isCommonAssetRequest } from "msw";
import { initialize, mswLoader } from "msw-storybook-addon";
import { createContext, type ReactNode, useContext, useState } from "react";
import { sb } from "storybook/test";

import { stackInSearch } from "@/components/layout/detail-drawer/detail-stack";
import { Toaster } from "@/components/ui/sonner";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { handlers } from "@/mocks/handlers";
import { ThemeProvider } from "@/runtime/theme/ThemeContext";

import "@/styles.css";

// A component reads the time from `useNow`; in a story that is the story clock, so the fixtures and
// the render read one instant even when a run crosses midnight (`src/stories/story-clock.ts`).
// oxlint-disable-next-line import/no-relative-parent-imports -- sb.mock resolves its path with Node's resolver, which does not know the "@/" alias.
sb.mock(import("../src/components/common/use-now.ts"));

initialize(
	{
		onUnhandledRequest(request, print) {
			if (
				!isCommonAssetRequest(request) &&
				new URL(request.url).origin === window.location.origin
			) {
				print.error();
			}
		},
		quiet: true,
		serviceWorker: { url: "./mockServiceWorker.js" },
	},
	handlers,
);

const withQueryClient: Decorator = (Story) => {
	const queryClient = new QueryClient({
		defaultOptions: {
			queries: {
				retry: false,
				refetchOnWindowFocus: false,
				refetchOnReconnect: false,
				staleTime: Number.POSITIVE_INFINITY,
			},
			mutations: { retry: false },
		},
	});
	return (
		<QueryClientProvider client={queryClient}>
			<Story />
		</QueryClientProvider>
	);
};

/**
 * A story that renders what the app reads from the address — a level open in the detail stack, say —
 * starts the router there with `parameters: { router: { initialUrl: "/?detail=…" } }`.
 */
const StoryContentContext = createContext<ReactNode>(null);

function StoryContent(): ReactNode {
	return useContext(StoryContentContext);
}

function StoryRouter({ children, url }: { children: ReactNode; url?: string }) {
	const [router] = useState(() =>
		createRouter({
			...ROUTER_SEARCH,
			routeTree: createRootRoute({
				validateSearch: (search) => ({
					...search,
					detail: search.detail === undefined ? undefined : stackInSearch(search.detail),
				}),
				component: StoryContent,
			}),
			history: createMemoryHistory({ initialEntries: [url ?? "/"] }),
		}),
	);
	return (
		<StoryContentContext value={children}>
			<RouterProvider router={router} />
		</StoryContentContext>
	);
}

const withRouter: Decorator = (Story, { parameters }) => (
	<StoryRouter url={initialUrl(parameters.router)}>
		<Story />
	</StoryRouter>
);

function initialUrl(router: unknown): string | undefined {
	if (typeof router === "object" && router !== null && "initialUrl" in router) {
		return typeof router.initialUrl === "string" ? router.initialUrl : undefined;
	}
	return undefined;
}

/**
 * `__root.tsx` mounts one of these for the whole app, so a story without it has no error channel at
 * all: `toast.error` resolves, renders nowhere, and a play function asserting the failure path has
 * nothing to find. Mounted here rather than per story, because the surfaces that raise a toast are
 * spread across the app and the ones that forget to mount it are exactly the ones that need it.
 */
const withToaster: Decorator = (Story) => (
	<>
		<Story />
		<Toaster />
	</>
);

function StorybookThemeProvider({ theme, children }: { theme: string; children: ReactNode }) {
	return (
		<ThemeProvider
			key={theme}
			defaultTheme={theme === "dark" ? "dark" : "light"}
			persistent={false}
		>
			{children}
		</ThemeProvider>
	);
}

const preview: Preview = {
	// A story test plays at the width that Chromatic snapshots, 1440 px, unless the story names another
	// viewport. Before each story the test resizes the page to this global, or to 1200 px without it.
	initialGlobals: { viewport: { value: "desktop", isRotated: false } },
	parameters: {
		// Base UI focus guards redirect focus immediately but axe flags their hidden sentinels.
		// https://github.com/mui/base-ui/issues/4668
		a11y: {
			test: "error",
			// A modal makes the page behind it inert, under its scrim: no reader can reach or read it there.
			context: { exclude: ["[data-base-ui-focus-guard]", "[inert]"] },
			config: {
				rules: [
					// A tree item holds its open children, as the WAI-ARIA tree pattern nests them, so its
					// visible text runs past its name, which its label alone gives. The name still starts
					// with the visible label, which is what WCAG 2.5.3 asks.
					{ id: "label-content-name-mismatch", selector: ":not([role='treeitem'])" },
				],
			},
		},
		controls: {
			matchers: {
				color: /(?:background|color)$/iu,
				date: /Date$/u,
			},
		},
		docs: {
			story: {
				inline: true,
			},
		},
		chromatic: {
			viewports: [1440],
			disableSnapshot: false,
		},
		viewport: {
			options: {
				reflow: {
					name: "Reflow (320px)",
					styles: { width: "320px", height: "568px" },
				},
				zoom200: {
					name: "200% zoom (640px)",
					styles: { width: "640px", height: "480px" },
				},
				mobile: {
					name: "Mobile",
					styles: { width: "375px", height: "667px" },
				},
				phone390: {
					name: "Phone (390px)",
					styles: { width: "390px", height: "844px" },
				},
				tablet: {
					name: "Tablet",
					styles: { width: "768px", height: "1024px" },
				},
				desktop: {
					name: "Desktop",
					styles: { width: "1440px", height: "900px" },
				},
				wide: {
					name: "Wide Desktop",
					styles: { width: "1920px", height: "1080px" },
				},
			},
		},
	},
	loaders: [
		mswLoader,
		// The app loads the Markdown renderers on first use. Loading them before each story renders its
		// Markdown in the same pass as the rest of it, so a play function can read it at once. The
		// modules load dynamically so they stay out of the preview runtime chunk and its size budget.
		async () => {
			const [{ loadMarkdownRenderer }, { loadFeedbackMarkdown }] = await Promise.all([
				import("@/components/common/UntrustedMarkdown"),
				import("@/components/admin/practice-reviews/FeedbackBody"),
			]);
			await Promise.all([loadMarkdownRenderer(), loadFeedbackMarkdown()]);
			return {};
		},
	],
	decorators: [
		withQueryClient,
		withRouter,
		withToaster,
		withThemeByClassName({
			themes: {
				light: "light",
				dark: "dark",
			},
			defaultTheme: "light",
			parentSelector: "html",
		}),
		withThemeFromJSXProvider({
			themes: {
				light: { name: "light" },
				dark: { name: "dark" },
			},
			defaultTheme: "light",
			// The addon types `Provider` as `any`, so the shape it is called with — one entry of
			// `themes` above — is declared here.
			Provider: ({ theme, children }: { theme: { name: string }; children: ReactNode }) => (
				<StorybookThemeProvider theme={theme.name}>{children}</StorybookThemeProvider>
			),
		}),
	],
};

export default preview;
