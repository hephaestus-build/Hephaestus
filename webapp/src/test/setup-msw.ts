// Global Vitest setup: stand up the MSW Node server so RTL tests hit deterministic mocked endpoints
// (the same handlers Storybook uses). Handlers reset after each test so a `server.use(...)` override
// in one test never leaks into the next.

import path from "node:path";

import { configure, getConfig } from "@testing-library/react";
// oxlint-disable-next-line no-restricted-imports -- the setup mounts UI SDK's own overlay host, which no product component renders
import { OverlayHost } from "@ui-sdk/react/overlays";
import { act, createElement } from "react";
import { createRoot } from "react-dom/client";
import {
	afterAll,
	afterEach,
	beforeAll,
	beforeEach,
	vi,
	type RunnerTask,
	type RunnerTestFile,
} from "vitest";
import { toast } from "@/lib/toast";

import { client } from "@/api/client.gen";
import { clearDrafts } from "@/areas/mentoring/conversations/composer-drafts";
import environment from "@/environment";
import { handlerFailures, server, unansweredRequests } from "@/mocks/server";
import { FakeEventSource } from "@/test/fake-event-source";
import { ObserverStub } from "@/test/observers";
import { unansweredRequestDebt } from "@/test/unanswered-request-debt";

// The generated hey-api client resolves request paths against `baseUrl` (it does
// `new URL(path, baseUrl)`); with no baseUrl a relative path like `/user` throws
// "Failed to parse URL". In the app `client.setConfig` runs in `main.tsx`, which the
// test bundle never imports — so configure the app's base here. The MSW handlers use
// `*/path` wildcards, so this host is matched regardless of its exact value.
client.setConfig({ baseUrl: environment.serverUrl });

// A failed query prints the whole DOM into its error, and a wait discards the error of each attempt.
// Testing Library runs each attempt with its private `_disableExpensiveErrorDiagnostics` flag set and
// builds the timeout error again outside it, so only the discarded attempts skip the print.
const { getElementError } = getConfig();
configure({
	// Match rendered text separately from the copy UI SDK writes into its shared live regions, which
	// it appends to the body. A text query asks this for each element, and jsdom answers a selector
	// with a `data-` attribute several times slower.
	defaultIgnore: "script, style, [hidden], [hidden] *, body > [aria-live]",
	getElementError(message, container) {
		if (Reflect.get(getConfig(), "_disableExpensiveErrorDiagnostics") !== true) {
			return getElementError(message, container);
		}
		const error = new Error(message ?? "");
		error.name = "TestingLibraryElementError";
		return error;
	},
});

// jsdom has no ResizeObserver; UI SDK parts and app components observe element sizes.
vi.stubGlobal("ResizeObserver", ObserverStub);
// jsdom has no IntersectionObserver. A chart waits for it, so no chart draws in this project.
vi.stubGlobal("IntersectionObserver", ObserverStub);

/** Answers for the window that jsdom has, which is as wide as a small desktop. No other feature matches. */
function matchesWindow(query: string): boolean {
	const width = /^\(min-width: (?<pixels>\d+)px\)$/u.exec(query)?.groups?.pixels;
	return width !== undefined && Number(width) <= window.innerWidth;
}

// jsdom has no `matchMedia`; the toaster asks it for `prefers-reduced-motion` on mount.
if (typeof window !== "undefined" && typeof window.matchMedia !== "function") {
	window.matchMedia = (query: string) => ({
		matches: matchesWindow(query),
		media: query,
		onchange: null,
		// `MediaQueryList` still declares the pre-`addEventListener` pair, and library code
		// feature-detects it, so the stand-in has to answer to it as well.
		// oxlint-disable-next-line typescript/no-deprecated -- a polyfill has to implement the interface it stands in for
		addListener: vi.fn(),
		// oxlint-disable-next-line typescript/no-deprecated -- a polyfill has to implement the interface it stands in for
		removeListener: vi.fn(),
		addEventListener: vi.fn(),
		removeEventListener: vi.fn(),
		dispatchEvent: () => false,
	});
}

// jsdom exposes scrollTo but throws when the router restores scroll after navigation.
// Layout and scrolling are covered in browser tests, not this DOM-only environment.
window.scrollTo = () => {
	/* layout is not modelled here */
};

// jsdom has no pointer capture for gestures such as swiping a toast.
if (typeof Element.prototype.setPointerCapture !== "function") {
	Element.prototype.setPointerCapture = () => {
		/* no pointer to capture */
	};
	Element.prototype.releasePointerCapture = () => {
		/* no pointer to release */
	};
	Element.prototype.hasPointerCapture = () => false;
}

// jsdom has no scrollIntoView either; UI SDK's menu and our own scrolling call it.
if (typeof Element.prototype.scrollIntoView !== "function") {
	Element.prototype.scrollIntoView = () => {
		/* layout is not modelled here */
	};
}

// jsdom implements no Web Animations API. UI SDK asks a closing part for its running animations
// before it unmounts the part. No assertions depend on animations.
if (typeof Element.prototype.getAnimations !== "function") {
	Element.prototype.getAnimations = () => [];
}

declare global {
	var __UI_SDK_STRICT__: boolean | undefined;
}
// A UI SDK development warning, such as a control without a name, fails the test that caused it.
globalThis.__UI_SDK_STRICT__ = true;
// jsdom has no popover API and draws no top layer. UI SDK's testing guide lists these stubs.
HTMLElement.prototype.showPopover = () => {
	/* the top layer is not modelled here */
};
HTMLElement.prototype.hidePopover = () => {
	/* the top layer is not modelled here */
};
Element.prototype.checkVisibility = () => true;
document.elementFromPoint = () => null;
document.elementsFromPoint = () => [];
// jsdom's own stylesheet hides a popover that the stubbed `showPopover` never opened.
document.head.append(
	Object.assign(document.createElement("style"), {
		textContent: "[popover]:not([hidden]) { display: block !important }",
	}),
);

// jsdom has no EventSource; the conversation opens one wherever it shows. A test that drives
// the stream reads `FakeEventSource.latest()`. It is assigned, because a test's
// `vi.unstubAllGlobals()` would remove a stub for the rest of the file.
if (typeof globalThis.EventSource !== "function") {
	Object.assign(globalThis, { EventSource: FakeEventSource });
}

// The app places its toast region in the root route (`ToastHost`). A test of a hook, a component or a
// route that toasts without that root still needs a host: without one, UI SDK's development check
// (strict here) throws a second after the first toast, which can be after the test or its file ended.
// UI SDK's overlay host renders such a toast, and renders nothing while a placed region shows them. A
// setup file runs once for each test file, and the host stays until the file's environment ends,
// because a toast in the file's last second starts a check that must still find it. It mounts in
// `beforeAll`, after Testing Library marks the environment as one that supports `act`.
function mountOverlayHost() {
	const container = document.createElement("div");
	document.body.append(container);
	const root = createRoot(container);
	act(() => {
		root.render(createElement(OverlayHost));
	});
}

// A request that no handler answers fails the test that sent it, unless its file is still listed in
// `unansweredRequestDebt`. `@/mocks/server` answers it with a network error either way.
let currentFile: Readonly<RunnerTestFile> | undefined;
let fileSentUnansweredRequest = false;
beforeAll(() => {
	server.listen({ onUnhandledRequest: "error" });
	mountOverlayHost();
});
beforeEach(() => {
	// A request that an earlier test left in flight belongs to that test, not to this one.
	unansweredRequests.length = 0;
	handlerFailures.length = 0;
});
afterEach(({ task }) => {
	server.resetHandlers();
	// The toast queue and its live regions outlive the rendered test.
	act(() => {
		toast.dismiss();
	});
	for (const region of document.querySelectorAll("[data-ui-sdk-announcer]")) {
		region.remove();
	}
	// Drafts live for the tab; each test is a new tab.
	clearDrafts();
	// Session storage outlives a test too, such as the overview's remembered range: each test starts
	// as a fresh browser tab.
	sessionStorage.clear();
	FakeEventSource.instances = [];
	currentFile = task.file;
	// A handler that throws, such as a fixture lookup that finds no record, answers 500, and the test
	// would go on with a page that shows the failure instead of the data it meant to check.
	const failures = handlerFailures.splice(0);
	if (failures.length > 0) {
		throw new Error(
			`An MSW handler threw (docs/contributor/testing.mdx § Web app requests):\n${failures.join("\n")}`,
		);
	}
	const unanswered = unansweredRequests.splice(0);
	if (unanswered.length === 0) {
		return;
	}
	fileSentUnansweredRequest = true;
	if (!unansweredRequestDebt.has(debtKey(task.file.filepath))) {
		throw new Error(
			`No MSW handler answered (docs/contributor/testing.mdx § Web app requests):\n${unanswered.join("\n")}`,
		);
	}
});
afterAll(() => {
	server.close();
	if (currentFile === undefined) {
		return;
	}
	const key = debtKey(currentFile.filepath);
	if (unansweredRequestDebt.has(key) && !fileSentUnansweredRequest && ranInFull(currentFile)) {
		throw new Error(`${key} answers every request now: remove it from unansweredRequestDebt`);
	}
});

function debtKey(filepath: string): string {
	return path.relative(path.resolve(import.meta.dirname, "../.."), filepath);
}

/** A filtered run, such as `-t`, skips tests that may be the ones still sending a request. */
function ranInFull(task: Readonly<RunnerTask>): boolean {
	return task.type === "test" ? task.mode === "run" : task.tasks.every(ranInFull);
}
