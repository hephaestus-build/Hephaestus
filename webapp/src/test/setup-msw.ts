// Global Vitest setup: stand up the MSW Node server so RTL tests hit deterministic mocked endpoints
// (the same handlers Storybook uses). Handlers reset after each test so a `server.use(...)` override
// in one test never leaks into the next.

import path from "node:path";

import { configure, getConfig } from "@testing-library/react";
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
import environment from "@/environment";
import { clearDrafts } from "@/lib/composer-drafts";
import { handlerFailures, server, unansweredRequests } from "@/mocks/server";
import { FakeEventSource } from "@/test/fake-event-source";
import { ObserverStub } from "@/test/observers";
import { unansweredRequestDebt } from "@/test/unanswered-request-debt";

// DOM-only route tests exercise the form contract; the production runtime check uses real Monaco.
vi.mock("@/components/common/CodeEditor", async () => import("./code-editor.mock"));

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
	// UI SDK keeps closed content such as a tooltip in the page with `hidden`, which no reader sees.
	defaultIgnore: "script, style, [hidden], [hidden] *",
	getElementError(message, container) {
		if (Reflect.get(getConfig(), "_disableExpensiveErrorDiagnostics") !== true) {
			return getElementError(message, container);
		}
		const error = new Error(message ?? "");
		error.name = "TestingLibraryElementError";
		return error;
	},
});

// jsdom lays nothing out, but `getComputedStyle` still matches every rule of every stylesheet against
// the element, and the role queries call it for each candidate and its ancestors. This removes every
// stylesheet that the imports above inserted: today only Sonner's, which `@/lib/toast` loads. None of
// its rules hides an element, so no role query changes its answer.
for (const style of document.head.querySelectorAll("style")) {
	style.remove();
}

// jsdom has no ResizeObserver; Base UI's anchor positioning observes elements to keep a popup
// pinned to its trigger. A stub that never fires is enough — no assertion depends on the measurements.
vi.stubGlobal("ResizeObserver", ObserverStub);

// jsdom has no `matchMedia`; the toaster asks it for `prefers-reduced-motion` on mount.
if (typeof window !== "undefined" && typeof window.matchMedia !== "function") {
	window.matchMedia = (query: string) => ({
		matches: false,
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

// jsdom has no pointer capture; sonner asks for it on pointerdown to track a toast swipe.
if (typeof Element.prototype.setPointerCapture !== "function") {
	Element.prototype.setPointerCapture = () => {
		/* no pointer to capture */
	};
	Element.prototype.releasePointerCapture = () => {
		/* no pointer to release */
	};
	Element.prototype.hasPointerCapture = () => false;
}

// jsdom has no scrollIntoView either; Base UI calls it to keep the highlighted option in view.
if (typeof Element.prototype.scrollIntoView !== "function") {
	Element.prototype.scrollIntoView = () => {
		/* layout is not modelled here */
	};
}

// jsdom implements no Web Animations API. UI SDK asks a closing part for its running animations
// before it unmounts the part, and Base UI asks on a timer, which would otherwise throw *after* a
// test finished and surface as an unhandled error. No assertions depend on animations.
if (typeof Element.prototype.getAnimations !== "function") {
	Element.prototype.getAnimations = () => [];
}
// With `getAnimations` present, Base UI unmounts a closed popup only after an animation frame,
// and jsdom's frames run late when the machine is busy. Its own switch unmounts the popup when it closes.
// Base UI declares the switch in a `global.d.ts` that its package does not export, so it is declared here.
declare global {
	var BASE_UI_ANIMATIONS_DISABLED: boolean;
}
globalThis.BASE_UI_ANIMATIONS_DISABLED = true;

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
// the stream reads `FakeEventSource.latest()`.
if (typeof globalThis.EventSource !== "function") {
	vi.stubGlobal("EventSource", FakeEventSource);
}

// A request that no handler answers fails the test that sent it, unless its file is still listed in
// `unansweredRequestDebt`. `@/mocks/server` answers it with a network error either way.
let currentFile: Readonly<RunnerTestFile> | undefined;
let fileSentUnansweredRequest = false;
beforeAll(() => server.listen({ onUnhandledRequest: "error" }));
beforeEach(() => {
	// A request that an earlier test left in flight belongs to that test, not to this one.
	unansweredRequests.length = 0;
	handlerFailures.length = 0;
});
afterEach(({ task }) => {
	server.resetHandlers();
	// Sonner's toast store is a module singleton that outlives a test's render, and a `Toaster`
	// replays every still-active toast to itself on mount — so a toast raised in one test reappears
	// in the next one's DOM and answers its queries. Dismissing marks them all inactive, which is
	// what the replay reads.
	toast.dismiss();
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
