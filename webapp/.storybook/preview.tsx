import addonA11y from "@storybook/addon-a11y";
import addonDocs from "@storybook/addon-docs";
import addonThemes, {
	withThemeByClassName,
	withThemeFromJSXProvider,
} from "@storybook/addon-themes";
import { type Decorator, definePreview, type Loader, type Preview } from "@storybook/react-vite";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
	createMemoryHistory,
	createRootRoute,
	createRouter,
	Router,
	RouterProvider,
} from "@tanstack/react-router";
import { isCommonAssetRequest } from "msw";
import { initialize, mswLoader } from "msw-storybook-addon";
import { createContext, type ReactNode, useContext } from "react";
import { flushSync } from "react-dom";
import { clearAllMocks, configure, type MockInstance, sb, spyOn } from "storybook/test";

import { stackInSearch } from "@/components/layout/detail-drawer/detail-stack";
import { ToastHost } from "@/components/ui/ToastHost";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { handlers } from "@/mocks/handlers";
import { ThemeProvider } from "@/runtime/theme/ThemeContext";
import { ANIMATION_TIME_ATTRIBUTE } from "@/stories/animation-time";
import { setChangeSourceInput } from "@/stories/change-source-input";
import { nextFrame } from "@/test/async";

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

const withToastHost: Decorator = (Story) => (
	<>
		<Story />
		<ToastHost />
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

/*
 * The page setup every runner shares: the Storybook UI, Chromatic and the story tests open a story on
 * the same page, so a play function that passes in one passes in the others.
 *
 * Every animation and transition ends the moment it starts. A zero-duration animation applies its end
 * state when the style resolves, so an overlay never shows the opacity-0 first frame of its fade, in
 * which `toBeVisible()` reads it as hidden and fails by chance. The emulated reduced motion keeps fades,
 * so it does not prevent that frame. UI SDK's mount and unmount waits on `getAnimations()` resolve at
 * once. Two kinds of story still need time:
 * - one that tests a transition itself opts out with `withAnimationTime`;
 * - one that tests an overlay's arrival through UI SDK's `data-starting-style` frame, a lifecycle marker
 *   rather than a duration, waits with `expectSettledVisible`.
 * A popup holds that frame's styles until the next one, whatever the duration, so here the frame
 * starts opaque. Reduced motion leaves only the fade, and `translate` also centres a dialog.
 */
if (document.head.querySelector("style[data-story-no-animation-time]") === null) {
	const style = document.createElement("style");
	style.dataset.storyNoAnimationTime = "";
	const scope = `:root:not([${ANIMATION_TIME_ATTRIBUTE}])`;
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
	if (document.documentElement.hasAttribute(ANIMATION_TIME_ATTRIBUTE)) {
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

const beforeEachStory = () => {
	clearAllMocks();
	consoleErrors = spyOn(console, "error");
	// The UI SDK keeps its live regions on the document, outside any story's canvas, and makes a new one
	// on its next announcement when the old one is gone. Left in place, a region that an earlier story
	// filled is a `status` in a story that proves it shows none, which then fails by story order.
	for (const region of document.querySelectorAll("[data-ui-sdk-announcer]")) {
		region.remove();
	}
};

const afterEachStory = () => {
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
	await context.renderToCanvas();
	if (import.meta.env.PROD) {
		await pageSettled();
	}
	return context.canvas;
};

export default definePreview({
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
		routerLoader,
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
		withToastHost,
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
	addons: [addonDocs(), addonA11y(), addonThemes()],
});
