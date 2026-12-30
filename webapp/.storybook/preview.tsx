import addonA11y from "@storybook/addon-a11y";
import addonDocs from "@storybook/addon-docs";
import addonThemes, { DecoratorHelpers } from "@storybook/addon-themes";
import { type Decorator, definePreview, type Loader, type Preview } from "@storybook/react-vite";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
	createMemoryHistory,
	createRootRoute,
	createRouter,
	Router,
	RouterProvider,
} from "@tanstack/react-router";
import isChromatic from "chromatic/isChromatic";
import { isCommonAssetRequest } from "msw";
import { initialize, mswLoader } from "msw-storybook-addon";
import { createContext, lazy, type ReactNode, useContext } from "react";
import { flushSync } from "react-dom";
import { clearAllMocks, configure, type MockInstance, sb, spyOn } from "storybook/test";
import { themes } from "storybook/theming";

import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { ToastHost } from "@/components/ui/ToastHost";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { toast } from "@/lib/toast";
import { handlers } from "@/mocks/handlers";
import { ThemeProvider } from "@/runtime/theme/ThemeContext";
import { ANIMATION_TIME_ATTRIBUTE } from "@/stories/animation-time";
import { setChangeSourceInput } from "@/stories/change-source-input";
import { nextFrame } from "@/test/async";

import "./preview.css";

// A component reads the time from `useNow`; in a story that is the story clock, so the fixtures and
// the render read one instant even when a run crosses midnight (`src/stories/story-clock.ts`).
// oxlint-disable-next-line import/no-relative-parent-imports -- sb.mock resolves its path with Node's resolver, which does not know the "@/" alias.
sb.mock(import("../src/hooks/use-now.ts"));

initialize(
	{
		onUnhandledRequest(request, print) {
			const url = new URL(request.url);
			// Vite loads raw assets outside the webapp, including the bundled catalog, as modules.
			const rawModule =
				url.pathname.startsWith("/@fs/") && url.searchParams.has("raw") && request.method === "GET";
			if (!rawModule && !isCommonAssetRequest(request) && url.origin === window.location.origin) {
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
 * Set `previousUrl` beside `initialUrl` to give Back a page to return to.
 */
const StoryContentContext = createContext<ReactNode>(null);

function StoryContent(): ReactNode {
	return useContext(StoryContentContext);
}

function storyRouter(initialEntries: string[]) {
	return createRouter({
		...ROUTER_SEARCH,
		routeTree: createRootRoute({
			validateSearch: (search) => ({
				...search,
				detail: search.detail === undefined ? undefined : stackInSearch(search.detail),
			}),
			component: StoryContent,
		}),
		history: createMemoryHistory({ initialEntries }),
	});
}

/**
 * The router matches its first route asynchronously. Loaded here, before the story renders, it
 * mounts with its route resolved, so the story is in the document when its play function starts,
 * in the Storybook UI as in a story test.
 */
const routerLoader: Loader = async ({ parameters }) => {
	const router = storyRouter(storyHistoryEntries(parameters.router));
	await router.load();
	return { router };
};

const withRouter: Decorator = (Story, { loaded }) => {
	const router: unknown = loaded.router;
	if (!(router instanceof Router)) {
		throw new TypeError("The story router loader did not run");
	}
	return (
		<StoryContentContext value={<Story />}>
			<RouterProvider router={router} />
		</StoryContentContext>
	);
};

function storyHistoryEntries(router: unknown): string[] {
	if (typeof router !== "object" || router === null) {
		return ["/"];
	}
	const initialUrl =
		"initialUrl" in router && typeof router.initialUrl === "string" ? router.initialUrl : "/";
	return "previousUrl" in router && typeof router.previousUrl === "string"
		? [router.previousUrl, initialUrl]
		: [initialUrl];
}

const withToastHost: Decorator = (Story, { viewMode }) => (
	<>
		<Story />
		{viewMode !== "docs" && <ToastHost />}
	</>
);

DecoratorHelpers.initializeThemeState(["light", "dark"], "light");

const withTheme: Decorator = (Story, context) => {
	// Story globals override the toolbar, including a theme passed in the URL.
	const comparison = window.frameElement?.closest("iframe")?.dataset.reviewTheme;
	const requested = comparison ?? DecoratorHelpers.pluckThemeFromContext(context);
	const theme = requested === "dark" ? "dark" : "light";
	return (
		<ThemeProvider
			key={theme}
			defaultTheme={theme}
			persistent={false}
			scope={context.viewMode === "docs" ? "subtree" : "document"}
		>
			<Story />
		</ThemeProvider>
	);
};

// Automated plays need stable frames for focus and visibility assertions. Release the clock
// for people exploring a story after its play and for standalone docs such as the library.
const automated = import.meta.env.MODE === "test" || isChromatic();
document.documentElement.toggleAttribute("data-story-testing", automated);
if (document.head.querySelector("style[data-story-no-animation-time]") === null) {
	const style = document.createElement("style");
	style.dataset.storyNoAnimationTime = "";
	const scope = `:root[data-story-testing]:not([${ANIMATION_TIME_ATTRIBUTE}])`;
	style.textContent = `${scope} *, ${scope} *::before, ${scope} *::after {
	animation-duration: 0s !important;
	animation-delay: 0s !important;
	transition-duration: 0s !important;
	transition-delay: 0s !important;
}
${scope} [data-starting-style] {
	opacity: 1 !important;
}`;
	document.head.append(style);
}

declare global {
	var __UI_SDK_STRICT__: boolean | undefined;
}
// A UI SDK development warning, such as a control without a name, fails the story that caused it.
globalThis.__UI_SDK_STRICT__ = true;

// UI SDK moves a drawer with the Web Animations API, which the stylesheet above cannot reach, so its
// timing is zeroed here too. The story tests run every story file in one page, so this patches once.
// oxlint-disable-next-line typescript/unbound-method -- called below with each element as `this`.
const timedAnimate = Element.prototype.animate;
function animateWithoutTime(
	this: Element,
	keyframes: Keyframe[] | PropertyIndexedKeyframes | null,
	options?: number | KeyframeAnimationOptions,
): Animation {
	if (
		document.documentElement.dataset.storyTesting === undefined ||
		document.documentElement.hasAttribute(ANIMATION_TIME_ATTRIBUTE)
	) {
		return timedAnimate.call(this, keyframes, options);
	}
	const timing = typeof options === "object" ? options : {};
	return timedAnimate.call(this, keyframes, { ...timing, duration: 0, delay: 0 });
}
if (timedAnimate.name !== animateWithoutTime.name) {
	Element.prototype.animate = animateWithoutTime;
}

// UI SDK keeps closed content such as a tooltip in the page with `hidden`, which no reader sees.
configure({ defaultIgnore: "script, style, [hidden], [hidden] *" });

/**
 * React reports duplicate or missing keys only on `console.error` and renders on. A row with a
 * shared key can be dropped or duplicated, so a story that logs one fails.
 */
const KEY_ERRORS = [
	/Encountered two children with the same key/u,
	/Each child in a list should have a unique "key" prop/u,
];

let consoleErrors: MockInstance<typeof console.error> | undefined;

const beforeEachStory = ({ viewMode }: { viewMode: string }) => {
	if (viewMode === "docs") {
		return;
	}
	document.documentElement.dataset.storyTesting = "";
	clearAllMocks();
	consoleErrors = spyOn(console, "error");
	// The UI SDK keeps its live regions on the document, outside any story's canvas, and makes a new one
	// on its next announcement when the old one is gone. Left in place, a region that an earlier story
	// filled is a `status` in a story that proves it shows none, which then fails by story order.
	for (const region of document.querySelectorAll("[data-ui-sdk-announcer]")) {
		region.remove();
	}
	// An error stays until the reader closes it, and every story shares the toast queue. Left open, it adds
	// its button and its list item to the stories that follow.
	return () => {
		document.documentElement.toggleAttribute("data-story-testing", automated);
		toast.dismiss();
	};
};

const afterEachStory = ({ viewMode }: { viewMode: string }) => {
	if (viewMode === "docs") {
		return;
	}
	document.documentElement.toggleAttribute("data-story-testing", automated);
	const keyErrors = (consoleErrors?.mock.calls ?? [])
		.map((args) => args.map(String).join(" "))
		.filter((text) => KEY_ERRORS.some((pattern) => pattern.test(text)));
	consoleErrors?.mockRestore();
	if (keyErrors.length > 0) {
		throw new Error(`React reported a key error:\n${keyErrors.join("\n")}`);
	}
};

/**
 * Storybook commits each user event inside React's `act`, which a production build of React does
 * not have. Without it, a play's next step runs before React has committed the last event. Commit
 * each event synchronously instead, so a play sees the same page in the built Storybook as in the
 * story tests. This runs after the renderer's own setup, which it replaces.
 */
const commitEachEvent = () => {
	if (!import.meta.env.PROD) {
		return;
	}
	configure({
		// The type says `void`, but user-event reads the result: whether the event was canceled.
		// oxlint-disable-next-line typescript/strict-void-return
		eventWrapper: flushSync,
	});
};

/** Resolves once the page has gone three frames without a DOM change, or after a second at most. */
async function pageSettled(): Promise<void> {
	let changes = 0;
	const observer = new MutationObserver(() => {
		changes += 1;
	});
	observer.observe(document.body, {
		attributes: true,
		characterData: true,
		childList: true,
		subtree: true,
	});
	const deadline = performance.now() + 1000;
	try {
		for (let quietFrames = 0; quietFrames < 3 && performance.now() < deadline;) {
			const before = changes;
			await nextFrame();
			quietFrames = changes === before ? quietFrames + 1 : 0;
		}
	} finally {
		observer.disconnect();
	}
}

/** Storybook gives `mount` a context with `renderToCanvas`, which its public type leaves out. */
const canRender = (context: object): context is { renderToCanvas: () => Promise<void> } =>
	"renderToCanvas" in context && typeof context.renderToCanvas === "function";

/**
 * The story tests render each story inside React's `act`, so its effects and the updates they
 * start have run before the play. A production build of React has no `act`, and the play would
 * start on a page that is still changing. There, it starts once the page has settled.
 */
const mountSettled: NonNullable<Preview["mount"]> = (context) => async (ui) => {
	if (!canRender(context)) {
		throw new TypeError("Storybook did not pass renderToCanvas to mount");
	}
	if (ui != null) {
		context.originalStoryFn = () => ui;
	}
	// Auto-focus inside a same-origin frame can move the reader to another example as it loads.
	const embedded = window.frameElement?.matches("iframe[data-docs-example]") === true;
	if (embedded) {
		document.documentElement.inert = true;
	}
	try {
		await context.renderToCanvas();
		if (embedded || import.meta.env.PROD) {
			await pageSettled();
		}
	} finally {
		if (embedded) {
			document.documentElement.inert = false;
		}
	}
	return context.canvas;
};

/** Use a separate document for page anchors, open dialogs and focus on arrival. */
export const isolatedDocs = { story: { inline: false, height: "32rem" } };

export default definePreview({
	tags: ["autodocs"],
	// A story test plays at the width that Chromatic snapshots, 1440 px, unless the story names another
	// viewport. Before each story the test resizes the page to this global, or to 1200 px without it.
	initialGlobals: { viewport: { value: "desktop", isRotated: false } },
	beforeAll: async () => {
		commitEachEvent();
		// The story tests send real browser input, which UI SDK reports as keyboard or mouse. Storybook's
		// own events are synthetic, which it reports as programmatic.
		if (import.meta.env.MODE === "test") {
			const { userEvent } = await import("vitest/browser");
			setChangeSourceInput(userEvent);
		}
	},
	mount: mountSettled,
	beforeEach: beforeEachStory,
	afterEach: afterEachStory,
	parameters: {
		a11y: {
			test: "error",
			// A modal makes the page behind it inert, under its scrim: no reader can reach or read it there.
			context: { exclude: ["[inert]"] },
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
			sort: "requiredFirst",
			matchers: {
				// Drawer.themeColor is a boolean. Only infer a color picker for CSS values.
				color: /^(?:color|backgroundColor)$/u,
				date: /Date$/u,
			},
		},
		docs: {
			theme: { ...themes.light, fontBase: "var(--font-sans)" },
			page: lazy(async () => import("./ComponentDocs")),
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
		routerLoader,
		// Load Markdown before the first render so plays can read it at once. The dynamic import
		// keeps the renderer out of the preview runtime chunk and its size budget.
		async () => {
			const { loadMarkdownRenderer } =
				await import("@/components/patterns/content/UntrustedMarkdown");
			await loadMarkdownRenderer();
			return {};
		},
		// A story shows a level as a page does after its first one. The story of `LevelPending` shows
		// what stands in during the load of that code.
		async () => {
			const { loadLevelParts } = await import("@/components/patterns/details/drawer/level-parts");
			await loadLevelParts();
			return {};
		},
	],
	decorators: [withQueryClient, withRouter, withToastHost, withTheme],
	addons: [addonDocs(), addonA11y(), addonThemes()],
});
