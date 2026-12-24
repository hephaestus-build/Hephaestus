import { cleanup, fireEvent, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { RequestHandler } from "msw";
import { afterAll, beforeAll, expect, it, vi } from "vitest";

import type * as TooltipModule from "@/components/ui/tooltip";
import type * as AllowModule from "@/lib/page-tools/allow";
import type { pageBridge } from "@/lib/page-tools/bridge";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { withAttributeClosest } from "@/test/attribute-closest";
import { hasPendingSuspense } from "@/test/pending-suspense";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

type Agent = Awaited<ReturnType<typeof pageBridge>>["agent"];
type Entry = Extract<Awaited<ReturnType<Agent["query"]>>, readonly unknown[]>[number];
/** A step as the agent passes it to `allow`, with the control it is for. */
type Step = Parameters<typeof AllowModule.allowPageStep>[0] &
	Partial<Pick<Entry, "component" | "label">>;
type SectionOpening = Parameters<Agent["act"]>[0]["steps"][number] & { label: string };

/**
 * How many closed places one call of `query` opens before it stops without a report: `reach` in
 * `dist/page/agent/agent.js` of `@ui-sdk/core` 0.1.0-beta.25 (ADR 0170 § Confirmation).
 */
const QUERY_REACH = 24;

/** How many entries `query` returns before it cuts the rest into one `more` entry. */
const QUERY_CUT = 100;

/**
 * A page with many controls behind closed sections takes a few seconds per step there: each step opens
 * the places in front of its control, frame by frame. The review settings page has the most such
 * controls, and a CI runner on a shared host runs it a few times slower than a developer machine, so
 * the timeout only catches a sweep that hangs. The sweep over the pages that open_page opens takes it
 * too: it renders a page again for each pressable button.
 */
export const SWEEP_TIMEOUT = 300_000;

/** The steps that the production `allow` decided while the sweep ran. */
const decided: Step[] = [];

/**
 * The production `allow`, which also records each step it decides, so that the sweep sees each place
 * that `query` opened. A file that sweeps routes installs it as the factory of
 * `vi.mock("@/lib/page-tools/allow", …)`, imported inside the factory. This module imports the bridge
 * only inside `sweepRoute`, so the mock never waits for itself.
 */
export async function sweptAllow(
	original: () => Promise<typeof AllowModule>,
): Promise<typeof AllowModule> {
	const { allowPageStep: production } = await original();
	return {
		allowPageStep: (step) => {
			decided.push(step);
			return production(step);
		},
	};
}

/**
 * The tooltip primitive without its tooltip: each trigger renders as UI SDK renders one outside a
 * tooltip. Since the move to UI SDK, every tooltip is a component of the agent, and `query` lists
 * each one, though `snapshot` leaves out one that only repeats its trigger. A page with many reaches
 * the cut at {@link QUERY_CUT} entries, and each one costs the sweep a step. A tooltip only shows a
 * description, so it cannot save. A file that sweeps routes installs this as the factory of
 * `vi.mock("@/components/ui/tooltip", …)`.
 */
export async function sweptTooltip(): Promise<typeof TooltipModule> {
	const [{ Fragment, createElement }, { renderElement }] = await Promise.all([
		import("react"),
		import("@ui-sdk/react/primitive"),
	]);
	return {
		Tooltip: ({ children }) => createElement(Fragment, null, children),
		TooltipTrigger: ({ render, ...props }) =>
			renderElement("button", { type: "button", ...props }, render, { open: false }),
		TooltipContent: () => createElement(Fragment),
	};
}

/** The places that a person can open on the page: closed tabs, sections and collapsibles. */
function closedPlacesOnPage(): number {
	const places = document.querySelectorAll<HTMLElement>(
		[
			'[role="tab"]:not([aria-selected="true"])',
			'[data-slot$="accordion-trigger"][aria-expanded="false"]',
			'[data-slot$="collapsible-trigger"][aria-expanded="false"]',
		].join(", "),
	);
	return [...places].filter(
		(place) =>
			place.getAttribute("aria-disabled") !== "true" &&
			place.dataset.disabled === undefined &&
			place.closest("[inert], [hidden], [data-agent-hidden], [data-agent-confirm]") === null,
	).length;
}

function modalDialogs(): HTMLElement[] {
	return [...document.querySelectorAll<HTMLElement>('[role="dialog"], [role="alertdialog"]')];
}

/** Matches the section names that the bridge reports to the tabs and accordion items that open them. */
function namedSectionOpenings(entries: readonly Entry[]) {
	const openings = new Map<string, SectionOpening | undefined>();
	for (const entry of entries) {
		const action = entry.component === "tabs" ? "setValue" : "open";
		if (
			(entry.component !== "tabs" && entry.component !== "accordion") ||
			!entry.actions.includes(action)
		) {
			continue;
		}
		for (const item of entry.items ?? []) {
			const path = entry.section === undefined ? item.label : `${entry.section} > ${item.label}`;
			openings.set(
				path,
				openings.has(path)
					? undefined
					: { ref: entry.ref, action, args: [item.value], label: path },
			);
		}
	}
	return openings;
}

function numericValueToTry(entry: Entry): number | undefined {
	const { value } = entry;
	const min = typeof entry.min === "number" ? entry.min : undefined;
	const max = typeof entry.max === "number" ? entry.max : undefined;
	// The bridge reports a native input's numeric value as text and converts a number back to text
	// when it sets the input. Match a whole decimal value, including any fractional part or exponent.
	let number = typeof value === "number" ? value : undefined;
	if (
		entry.component === "input" &&
		typeof value === "string" &&
		/^-?(?:\d+(?:\.\d+)?|\.\d+)(?:e[+-]?\d+)?$/iu.test(value)
	) {
		number = Number(value);
	}
	if (number === undefined || !Number.isFinite(number)) {
		return min ?? max;
	}
	const step = typeof entry.step === "number" && entry.step > 0 ? entry.step : 1;
	const higher = number + step;
	// A native input can report its value without its ceiling. Step down from positive values
	// when it gives no bounds, so values such as a timeout at its ceiling can still change.
	const tryLower =
		typeof value === "string" && min === undefined && max === undefined && number > step;
	return tryLower || (max !== undefined && higher > max) ? number - step : higher;
}

/** The value that a step sets: another item, the other state, or a text. */
function argsFor(entry: Entry, action: string): unknown[] | undefined {
	switch (action) {
		case "setChecked": {
			return [entry.checked !== true];
		}
		case "setPressed": {
			return [entry.pressed !== true];
		}
		case "setOpen": {
			return [entry.open !== true];
		}
		case "clear": {
			return [];
		}
		case "open":
		case "close":
		case "toggle": {
			const item = entry.items?.[0];
			return item === undefined ? [] : [item.value];
		}
		case "setValue": {
			const other = entry.items?.find((item) => item.value !== entry.value);
			if (other !== undefined) {
				return [other.value];
			}
			if (entry.items !== undefined) {
				return undefined;
			}
			return [numericValueToTry(entry) ?? "Changed by the sweep"];
		}
		default: {
			return undefined;
		}
	}
}

async function pause(milliseconds: number): Promise<void> {
	const { promise, resolve } = deferred();
	setTimeout(resolve, milliseconds);
	return promise;
}

interface Work {
	isFetching: () => number;
	isMutating: () => number;
}

interface Navigation {
	state: { status: string; location: { href: string } };
}

function busy(queryClient: Work, router: Navigation): boolean {
	return (
		queryClient.isFetching() + queryClient.isMutating() > 0 ||
		router.state.status !== "idle" ||
		hasPendingSuspense()
	);
}

/**
 * Waits until no query or mutation runs, the router is idle and no part of the page waits for its
 * code, and the frames after it have passed. A part that waits has its controls and its reads still
 * to come.
 *
 * A press can start a navigation to a page whose code has not loaded yet, which takes seconds on a busy
 * runner. A sweep that went on would unmount that page in the middle of its load, and its router would
 * never become idle. So a page that does not settle within the route wait fails here, by name.
 *
 * Every step of a sweep ends here, and the few places that act before their wait check the signal
 * themselves. So a sweep whose test timed out stops at its next wait or check. Vitest does not wait
 * for the test's promise: it runs the next test in the same document, and each further render,
 * press or `cleanup()` of the old sweep would act on the next test's page.
 */
async function settle(queryClient: Work, router: Navigation, signal: AbortSignal) {
	const deadline = performance.now() + ROUTE_RENDER_WAIT.timeout;
	do {
		await pause(5);
		signal.throwIfAborted();
		if (performance.now() > deadline) {
			throw new Error(
				`The page at ${router.state.location.href} did not settle within ${ROUTE_RENDER_WAIT.timeout} ms: the router is ${router.state.status}, with ${queryClient.isFetching()} reads and ${queryClient.isMutating()} writes running, and ${hasPendingSuspense() ? "a part waits" : "no part waits"} for its code.`,
			);
		}
	} while (busy(queryClient, router));
	await pause(10);
	signal.throwIfAborted();
	// What the last commit mounted can start its work in the frames after it.
	if (busy(queryClient, router)) {
		await settle(queryClient, router, signal);
	}
}

/** How long a page that settled must stay unchanged. */
const QUIET_TIME = 350;

/**
 * Waits until a page that just rendered shows everything: no import runs, the page settled, and then
 * nothing changed for {@link QUIET_TIME}. The quiet time only covers what neither React nor the
 * router nor the query client reports, such as an effect that waits before it renders.
 */
async function settleWhole(...page: Parameters<typeof settle>) {
	let changed = true;
	const changes = new MutationObserver(() => {
		changed = true;
	});
	changes.observe(document.body, {
		attributes: true,
		characterData: true,
		childList: true,
		subtree: true,
	});
	const settled = async () => {
		await vi.dynamicImportSettled();
		await settle(...page);
	};
	try {
		await settled();
		while (changed) {
			changed = false;
			await pause(QUIET_TIME);
			// Work that started in the quiet time ends here, and what it shows is a change.
			await settled();
		}
	} finally {
		changes.disconnect();
	}
}

/**
 * Makes each animation frame as short as a timer tick, and returns what puts the frame back. The
 * page tools wait in frames: after each change they wait up to 30 for the page to take it, and each
 * wait that ends without a change runs all of them. A step that the page refuses, and each place
 * that `query` or `act` opens to reach a control, wait this way. jsdom paces a frame at 16 ms, and
 * the wait takes seconds. In a sweep, a frame has nothing to draw, and React commits on its own
 * tasks, so the wait ends when the page took the change, as it does with real frames.
 */
function withTimerFrames(): () => void {
	const frame = window.requestAnimationFrame;
	const cancelFrame = window.cancelAnimationFrame;
	window.requestAnimationFrame = (onFrame) =>
		window.setTimeout(() => onFrame(performance.now()), 0);
	// A frame is now a timer, so cancelling one must clear that timer.
	window.cancelAnimationFrame = (handle) => window.clearTimeout(handle);
	return () => {
		window.requestAnimationFrame = frame;
		window.cancelAnimationFrame = cancelFrame;
	};
}

export interface SweepReport {
	/** Each request other than `GET` that an allowed action caused, with the route and the control. */
	writes: string[];
	/** The entries that `query({ closed: true })` returned. */
	entries: number;
	/** The labels of the controls whose change came to the production `allow`, also when it refused. */
	reached: string[];
	/** Whether `query` cut its result into a `more` entry. */
	cut: boolean;
	/** The closed places that the page shows, and the places that `query` opened. */
	places: { onPage: number; opened: number };
}

/** A signed-in page that the sweep renders, and the main heading that shows it has its content. */
export interface SweptRoute {
	url: string;
	heading: string;
	/**
	 * Sweeps the page's controls in this many tests, each over one share of them in page order, on a
	 * page of its own. A page with many controls then fits one test's time limit on a loaded runner.
	 */
	parts?: number;
	/**
	 * The labels of controls that the sweep must reach here: those that write, and those whose code
	 * loads after the page. A sweep that missed one would find no write and pass. With several
	 * `parts`, the first one sweeps them, so that no other share decides whether they were reached.
	 */
	mustReach?: readonly (string | RegExp)[];
	/**
	 * Puts into this tab what the page reads from it before it renders, as the person's earlier steps
	 * did. Session storage is empty at the start of each test.
	 */
	seed?: () => void;
}

function isNamed(label: string | undefined, name: string | RegExp): boolean {
	return typeof name === "string" ? label === name : label !== undefined && name.test(label);
}

/**
 * Opening a section that is a route's search state remounts its panel, so a control that `query`
 * found there has a new ref, and the step that failed on the old ref left the section open. Acts once
 * more on the one control on the page with the same component and label, or on none if that is not
 * one.
 */
async function actOnRemounted(
	agent: Agent,
	entry: Entry,
	remembered: ReadonlySet<string>,
	step: { action: string; args: unknown[] },
) {
	const same = agent
		.snapshot()
		.filter(
			(each) =>
				each.offPage !== true &&
				!remembered.has(each.ref) &&
				each.component === entry.component &&
				each.label === entry.label,
		);
	const [only] = same;
	return same.length === 1 && only !== undefined
		? agent.act({ steps: [{ ref: only.ref, ...step }] })
		: undefined;
}

/**
 * Renders a signed-in route, lists every entry of `query({ closed: true })` and runs each action of
 * each entry through the production `allow` (ADR 0170 § Confirmation). A control that saves on a
 * change and carries no `data-agent-confirm` then sends its write, and the report names it.
 */
export async function sweepRoute(
	{ url: path, heading, parts = 1, mustReach = [], seed }: SweptRoute,
	signal: AbortSignal,
	share = 0,
): Promise<SweepReport> {
	const { pageBridge } = await import("@/lib/page-tools/bridge");
	const { agent } = await pageBridge();
	signal.throwIfAborted();
	// The bridge is one per page, so it still remembers the components of the routes that rendered
	// before this one in the file. They come back as `offPage` entries without actions, after the
	// page's own entries.
	const before = await agent.query({ closed: true });
	if ("error" in before || before.some((entry) => entry.component === "more")) {
		throw new Error(
			"The bridge remembers too many earlier pages to tell them apart. Sweep fewer routes in this file.",
		);
	}
	const remembered = new Set(before.map((entry) => entry.ref));
	signal.throwIfAborted();
	seed?.();
	const { queryClient, router } = renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { level: 1, name: heading }, ROUTE_RENDER_WAIT);
	signal.throwIfAborted();

	// The bridge waits for the page to take each change, so React commits as in a browser, not at the
	// end of an `act` scope. Testing Library's own waits do the same.
	const actEnvironment: unknown = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
	Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", false);
	await settleWhole(queryClient, router, signal);

	let current = "the page";
	const writes: string[] = [];
	const record = ({ request }: { request: Request }) => {
		if (request.method !== "GET") {
			const url = new URL(request.url);
			writes.push(`${path}: ${current} sent ${request.method} ${url.pathname}${url.search}`);
		}
	};
	server.events.on("request:start", record);
	const restoreFrames = withTimerFrames();
	const restoreClosest = withAttributeClosest();
	try {
		const onPage = closedPlacesOnPage();
		decided.length = 0;
		current = "query({ closed: true })";
		const found = await agent.query({ closed: true });
		await settle(queryClient, router, signal);
		if ("error" in found) {
			throw new Error(`${path}: query({ closed: true }) failed: ${found.error}`);
		}
		const placesOpened = decided.length;
		const kept = found.filter((entry) => entry.component !== "more");
		const own = (entry: Entry) =>
			!(entry.offPage === true && entry.actions.length === 0 && remembered.has(entry.ref));
		const entries = kept.filter(own);
		// `query` lists the page, then what it read behind closed places, then what left the page, and
		// cuts from the end. A cut that kept every own entry dropped only remembered ones.
		const last = kept.at(-1);
		const cut = kept.length < found.length && last !== undefined && own(last);
		const { href } = router.state.location;
		const dialogsAtStart = new Set(modalDialogs());
		const openAtStart = new Set(
			agent.snapshot().flatMap((each) => (each.open === true ? [each.ref] : [])),
		);
		// Puts back what a step opened or where it went, such as a confirmation dialog over the page, so
		// that the next step reaches the page. Closing it is a change too, and the sweep records its writes.
		const putBack = async () => {
			const opened = agent
				.snapshot()
				.filter((each) => each.open === true && !openAtStart.has(each.ref));
			for (const open of opened) {
				current = `closing ${open.component} "${open.label ?? open.ref}"`;
				await agent.act({ steps: [{ ref: open.ref, action: "setOpen", args: [false] }] });
				await settle(queryClient, router, signal);
			}
			// A dialog that is no component of the bridge closes on Escape, as it does for a person.
			for (const dialog of modalDialogs().filter((each) => !dialogsAtStart.has(each))) {
				current = `closing the dialog "${dialog.getAttribute("aria-label") ?? dialog.querySelector("h2")?.textContent ?? ""}"`;
				fireEvent.keyDown(dialog, { key: "Escape" });
				await settle(queryClient, router, signal);
			}
			if (router.state.location.href !== href) {
				current = `going back to ${href}`;
				router.history.push(href);
				await settle(queryClient, router, signal);
				return [];
			}
			return opened.flatMap((each) =>
				each.component === "collapsible"
					? [{ ref: each.ref, action: "setOpen", args: [true], label: each.label ?? each.ref }]
					: [],
			);
		};

		const namedOpenings = namedSectionOpenings(entries);
		const revealingSections = new Map<string, SectionOpening[]>();
		// One share of the controls in page order, so that a section's controls stay together.
		const swept = entries.filter((entry, index) =>
			mustReach.some((label) => isNamed(entry.label, label))
				? share === 0
				: Math.floor((index * parts) / entries.length) === share,
		);
		const reached = new Set<string>();
		for (const entry of swept) {
			let sections = entry.offPage === true ? (revealingSections.get(entry.ref) ?? []) : [];
			const named =
				entry.offPage === true
					? (entry.section?.split(" > ").flatMap((_, index, names) => {
							const opening = namedOpenings.get(names.slice(0, index + 1).join(" > "));
							return opening === undefined || opening.ref === entry.ref ? [] : [opening];
						}) ?? [])
					: [];
			for (const action of entry.actions) {
				// A press is refused before it reaches the control (decision 1), so it cannot write.
				if (action === "press") {
					continue;
				}
				const args = argsFor(entry, action);
				if (args === undefined) {
					continue;
				}
				// Reopen the sections already found during the sweep. The bridge otherwise searches
				// the closed sections again to reach this control.
				const needsNamedOpening =
					named.length > 0 &&
					!agent.snapshot().some((each) => each.ref === entry.ref && each.offPage !== true);
				const openings = needsNamedOpening ? [...named, ...sections] : sections;
				for (const { label, ...step } of openings) {
					current = `opening "${label}"`;
					await agent.act({ steps: [step] });
					await settle(queryClient, router, signal);
				}
				current = `${entry.component} "${entry.label ?? entry.ref}"${entry.section === undefined ? "" : ` in ${entry.section}`} ${action}(${args.map((arg) => JSON.stringify(arg)).join(", ")})`;
				// A refused or failed step changed nothing; the sweep only counts the requests it caused.
				decided.length = 0;
				let result = await agent.act({ steps: [{ ref: entry.ref, action, args }] });
				if (result.error?.message.startsWith(`No component "${entry.ref}"`) === true) {
					signal.throwIfAborted();
					result = (await actOnRemounted(agent, entry, remembered, { action, args })) ?? result;
				}
				// `act` also decides the places that it opens to look for the control, so the control's own
				// step names it. A control that remounted has another ref (see `actOnRemounted`).
				const tried = decided.some(
					(step) =>
						step.action === action &&
						step.component === entry.component &&
						step.label === entry.label,
				);
				if (entry.label !== undefined && tried) {
					reached.add(entry.label);
				}
				await settle(queryClient, router, signal);
				const restored = await putBack();
				// If the section itself appeared, the result also includes what the bridge found
				// on the way to it. Only remember controls revealed by a section already on the page.
				const openedSection =
					result.ok &&
					restored.some((section) => section.ref === entry.ref) &&
					!result.appeared.some((child) => child.ref === entry.ref);
				for (const child of openedSection ? result.appeared : []) {
					revealingSections.set(child.ref, restored);
				}
				if (entry.offPage === true) {
					sections = restored;
				}
			}
		}
		return {
			writes,
			entries: swept.length,
			reached: [...reached],
			cut,
			places: { onPage, opened: placesOpened },
		};
	} finally {
		server.events.removeListener("request:start", record);
		// After a timeout the next test owns the document and these globals (see `settle`).
		if (!signal.aborted) {
			restoreFrames();
			restoreClosest();
			Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", actEnvironment);
		}
	}
}

/**
 * Controls whose press writes by their kind: a submit button and a button of a destructive variant.
 * The press sweep also finds the buttons that write by what they do, so this is only a fast first pass
 * that needs no press (it also names a submit that is disabled until the person edits).
 */
const CONSEQUENTIAL_CONTROLS = 'button[type="submit"], button[data-variant^="destructive"]';

/** A search box submits a query, not a change. Page tools cannot reach `data-agent-hidden`. */
const NOT_CONSEQUENTIAL_HERE = '[role="search"], [data-agent-hidden]';

/** A button that only opens a closed place. The change sweep opens these and puts them back. */
const PLACE_OPENERS =
	'[role="tab"], [data-slot$="accordion-trigger"], [data-slot$="collapsible-trigger"]';

/** What a person presses: a button with no other role, such as a switch or a combobox, or a `role="button"`. */
const BUTTONS = 'button:not([role]), [role="button"]';

function accessibleNameOf(control: HTMLElement): string {
	const text = (control.getAttribute("aria-label") ?? control.textContent).trim();
	return text || control.title || "(no name)";
}

function reachableControls(selector: string): HTMLElement[] {
	return [...document.querySelectorAll<HTMLElement>(selector)].filter(
		(control) => control.closest(NOT_CONSEQUENTIAL_HERE) === null,
	);
}

/** The buttons that the press sweep presses, in page order: not disabled, not already named by kind. */
function pressableButtons(): HTMLElement[] {
	return reachableControls(BUTTONS).filter(
		(button) =>
			!button.matches(
				`${CONSEQUENTIAL_CONTROLS}, ${PLACE_OPENERS}, :disabled, [aria-disabled="true"]`,
			),
	);
}

/** The same button in a fresh render of the page; a page that renders differently each time is a broken fixture. */
function pressableAt(index: number): HTMLElement {
	const button = pressableButtons()[index];
	if (button === undefined) {
		throw new Error(`A fresh render of the page has no pressable button at position ${index}.`);
	}
	return button;
}

/** The consequential controls that page tools can reach on a route, and those of them without a mark. */
export interface ControlSweep {
	/** Each consequential control that page tools can reach, by `<path>: "<name>"`. */
	checked: string[];
	/** Those of them with no `data-agent-confirm` on themselves or on an ancestor. */
	unmarked: string[];
}

/** A page that has rendered and has no query or navigation left to wait for. */
async function renderSettled({ url: path, heading, seed }: SweptRoute, signal: AbortSignal) {
	seed?.();
	const rendered = renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { level: 1, name: heading }, ROUTE_RENDER_WAIT);
	await settle(rendered.queryClient, rendered.router, signal);
	return rendered;
}

/**
 * Names each consequential control that page tools can reach on a route, and each of them that
 * carries no `data-agent-confirm` on itself or on an ancestor (ADR 0170 decision 3). A control is
 * consequential when it is a submit or destructive button, or when a press of it, in a fresh render of
 * the page, sends a request other than `GET` or opens a confirmation (`role="alertdialog"`) whose
 * confirm writes. A press that opens a plain dialog counts only through the submit and destructive
 * buttons in it. The sweep over a change never finds these, since a press is refused before it reaches
 * the control.
 */
export async function sweepControlsOn(
	route: SweptRoute,
	signal: AbortSignal,
): Promise<ControlSweep> {
	const { url: path } = route;
	const actEnvironment: unknown = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
	Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", false);
	const consequential: { name: string; marked: boolean }[] = [];
	const named = (control: HTMLElement) => `${path}: "${accessibleNameOf(control)}"`;
	const consider = (control: HTMLElement, name = named(control)) =>
		consequential.push({ name, marked: control.closest("[data-agent-confirm]") !== null });
	let writes = 0;
	const record = ({ request }: { request: Request }) => {
		writes += request.method === "GET" ? 0 : 1;
	};
	try {
		const first = await renderSettled(route, signal);
		// The later renders of this route show their lazy parts at once.
		await settleWhole(first.queryClient, first.router, signal);
		for (const control of reachableControls(CONSEQUENTIAL_CONTROLS)) {
			consider(control);
		}
		const pressable = pressableButtons().length;
		cleanup();
		for (let index = 0; index < pressable; index += 1) {
			const { queryClient, router } = await renderSettled(route, signal);
			const button = pressableAt(index);
			const name = named(button);
			writes = 0;
			const hrefBefore = router.state.location.href;
			const dialogsBefore = new Set(document.querySelectorAll('[role="dialog"]'));
			server.events.on("request:start", record);
			try {
				await userEvent.click(button);
				await settle(queryClient, router, signal);
			} finally {
				server.events.removeListener("request:start", record);
			}
			const confirmations = document.querySelectorAll('[role="alertdialog"]');
			if (writes > 0 || confirmations.length > 0) {
				consider(button, name);
			}
			// A plain dialog is a form or a view, and its own submit and destructive buttons write. A mark on
			// the button that opens it already stops the page tools in front of the dialog.
			// A press that goes to another page has that page's own sweep.
			const stopped =
				button.closest("[data-agent-confirm]") !== null ||
				router.state.location.href !== hrefBefore;
			const opened = [...document.querySelectorAll('[role="dialog"]')].filter(
				(dialog) => !dialogsBefore.has(dialog) && !stopped,
			);
			for (const dialog of opened) {
				for (const inner of dialog.querySelectorAll<HTMLElement>(CONSEQUENTIAL_CONTROLS)) {
					consider(inner, `${name} > "${accessibleNameOf(inner)}"`);
				}
			}
			cleanup();
		}
		return {
			checked: consequential.map(({ name }) => name),
			unmarked: consequential.filter(({ marked }) => !marked).map(({ name }) => name),
		};
	} finally {
		// After a timeout the next test owns the document and these globals (see `settle`).
		if (!signal.aborted) {
			cleanup();
			Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", actEnvironment);
		}
	}
}

/** What the page tools read on a route, and how much of it `query` reached. */
export interface RouteRead extends Omit<SweepReport, "writes" | "reached"> {
	/** The serialized result of `snapshot()` and of `query({ closed: true })`, every field included. */
	text: string;
}

/**
 * Renders a signed-in route, lets `prepare` act as the person, such as opening every result, and
 * returns everything that `snapshot` and `query({ closed: true })` give a page tool there. The
 * other-person sweep (ADR 0170 § Confirmation) searches it for another person's text.
 */
export async function readRoute(
	{ url: path, heading, seed }: SweptRoute,
	signal: AbortSignal,
	prepare?: () => Promise<void>,
): Promise<RouteRead> {
	const { pageBridge } = await import("@/lib/page-tools/bridge");
	const { agent } = await pageBridge();
	signal.throwIfAborted();
	seed?.();
	const { queryClient, router } = renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { level: 1, name: heading }, ROUTE_RENDER_WAIT);
	signal.throwIfAborted();
	await prepare?.();
	signal.throwIfAborted();
	const actEnvironment: unknown = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
	Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", false);
	const restoreFrames = withTimerFrames();
	const restoreClosest = withAttributeClosest();
	try {
		await settleWhole(queryClient, router, signal);
		const onPage = closedPlacesOnPage();
		const snapshot = agent.snapshot();
		decided.length = 0;
		const found = await agent.query({ closed: true });
		await settle(queryClient, router, signal);
		if ("error" in found) {
			throw new Error(`${path}: query({ closed: true }) failed: ${found.error}`);
		}
		return {
			text: JSON.stringify([snapshot, found]),
			entries: found.filter((entry) => entry.component !== "more" && entry.offPage !== true).length,
			cut: found.some((entry) => entry.component === "more"),
			places: { onPage, opened: decided.length },
		};
	} finally {
		// After a timeout the next test owns the document and these globals (see `settle`).
		if (!signal.aborted) {
			restoreFrames();
			restoreClosest();
			Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", actEnvironment);
		}
	}
}

/**
 * Asserts that the sweep saw the whole route (ADR 0170 § Confirmation): `query` reached every closed
 * place of the page, without its walk limit or its cut.
 */
export function expectWholePage(report: Omit<SweepReport, "writes" | "reached">) {
	expect(report.cut, `query cut its result at ${QUERY_CUT} entries`).toBe(false);
	expect(
		report.places.opened,
		"query reached fewer closed places than the page shows",
	).toBeGreaterThanOrEqual(report.places.onPage);
	expect(
		report.places.opened,
		`query may have stopped at its walk limit of ${QUERY_REACH} places`,
	).toBeLessThan(QUERY_REACH);
	expect(report.entries).toBeGreaterThan(0);
}

/**
 * One test per route: the sweep renders it against the populated fixtures and fails on any write that
 * an allowed action causes. The file that calls it installs `sweptAllow`.
 */
export function sweepEach(routes: Record<string, SweptRoute>, handlers: () => RequestHandler[]) {
	const swept = Object.values(routes);
	// The sweep asks every control for values that a person rarely picks, such as an empty selection on
	// a toggle group that needs one, so some controls refuse a value without `details.cancel()`. UI SDK
	// warns about each refusal a second later. Its documented strict switch has no filter by warning
	// or component, so these files turn it off as a whole and count writes only; this also hides an
	// unrelated warning here. Remove the switch when hephaestus-build/Hephaestus#5864 is done.
	let strict: boolean | undefined;
	beforeAll(async () => {
		strict = globalThis.__UI_SDK_STRICT__;
		globalThis.__UI_SDK_STRICT__ = false;
		await loadRouteCode(...swept.map(({ url }) => url));
	}, ROUTE_RENDER_WAIT.timeout);
	afterAll(() => {
		globalThis.__UI_SDK_STRICT__ = strict;
	});
	const cases = swept.flatMap((route) => {
		const parts = route.parts ?? 1;
		return Array.from({ length: parts }, (_, share) => ({
			route,
			share,
			mustReach: share === 0 ? (route.mustReach ?? []) : [],
			name: parts === 1 ? route.url : `${route.url} (controls ${share + 1} of ${parts})`,
		}));
	});
	it.for(cases)(
		"$name saves nothing that the page tools change",
		{ timeout: SWEEP_TIMEOUT },
		async ({ route, share, mustReach }, { signal }) => {
			server.use(...handlers());
			const report = await sweepRoute(route, signal, share);
			expect(
				report.writes,
				"A control that saves on a change takes data-agent-confirm with one sentence that says what it does, on the control itself (ADR 0170 decision 3).",
			).toStrictEqual([]);
			expectWholePage(report);
			expect(
				mustReach.filter((label) => !report.reached.some((each) => isNamed(each, label))),
				"The sweep did not reach a control that `mustReach` names. If the page no longer has it, take it out of the list.",
			).toStrictEqual([]);
		},
	);
}
