import { createScrollAreaController } from "@ui-sdk/core/scroll-area";
import { checkDirection, checkServer, mount } from "@ui-sdk/core/testing";
import { describe, expect, it, vi } from "vitest";

import { createMessageLogController, messageLog } from "./message-log";

// jsdom has no layout, so these pin what needs none, with geometry stubbed where a test needs a
// place. Positions in a real layout are the message scroller's stories.
const MARKUP = `<root>
	<start></start>
	<div data-slot="scroll-area-viewport">
		<list>
			<row value="a">A question</row>
			<row value="b" anchor="true">B question</row>
			<room></room>
		</list>
	</div>
</root>`;

function scrollArea({ atStart = false } = {}) {
	return { ...createScrollAreaController(), isAtStart: () => atStart };
}

type View = ReturnType<typeof mountLog>["view"];

function partOf(view: View, slot: "list" | "row", key?: string) {
	const element = view.part(slot, key);
	if (element === undefined) {
		throw new Error(`The markup has no ${slot} ${key ?? ""}.`);
	}
	return element;
}

/** Puts a row 300 px down the view: jsdom lays out nothing. */
function rowOf(view: View, key: string) {
	const row = partOf(view, "row", key);
	vi.spyOn(row, "getBoundingClientRect").mockReturnValue(new DOMRect(0, 300, 100, 50));
	return row;
}

/** Records the viewport's scrolls: jsdom's elements have no `scrollTo`. */
function scrollsOf(viewport: HTMLElement) {
	const scrolls: ScrollToOptions[] = [];
	Object.assign(viewport, { scrollTo: (options: ScrollToOptions) => scrolls.push(options) });
	return scrolls;
}

function mountLog(options: Partial<Parameters<typeof mount<typeof messageLog>>[1]> = {}) {
	const view = mount(messageLog, { peek: 64, scrollArea: scrollArea(), ...options }, MARKUP);
	const viewport = view.root.querySelector<HTMLElement>('[data-slot="scroll-area-viewport"]');
	if (viewport === null) {
		throw new Error("The markup has no viewport.");
	}
	// jsdom's views have no height, and a view without one places nothing. Lower than a stubbed row.
	const size = { height: 40 };
	Object.defineProperty(viewport, "clientHeight", { get: () => size.height });
	// The rows take no height of their own here, so what scrolls is the view and the room below it.
	Object.defineProperty(viewport, "scrollHeight", { get: () => size.height + view.state.room });
	return { view, viewport, size };
}

describe("messageLog", () => {
	it("marks the log, its rows and the empty room", () => {
		const { view } = mountLog();
		try {
			const log = view.part("list");
			expect(log?.getAttribute("role")).toBe("log");
			expect(log?.getAttribute("aria-relevant")).toBe("additions");
			expect(log?.dataset.slot).toBe("message-log-list");
			const anchor = view.part("row", "b");
			expect(anchor?.dataset.messageId).toBe("b");
			expect(anchor?.dataset.scrollAnchor).toBe("");
			expect(view.part("row", "a")?.dataset.scrollAnchor).toBeUndefined();
			const room = view.part("room");
			expect(room?.hidden).toBe(true);
			expect(room?.getAttribute("aria-hidden")).toBe("true");
			expect(room?.style.getPropertyValue("--message-log-room")).toBe("0px");
		} finally {
			view.unmount();
		}
	});

	it("puts a message at the top, with room below it to sit that high", () => {
		const { view, viewport } = mountLog();
		try {
			const scrolls = scrollsOf(viewport);
			rowOf(view, "a");
			view.api.scrollToMessage("a");
			expect(scrolls).toStrictEqual([{ top: 300, behavior: "instant" }]);
			expect(view.state.room).toBe(300);
			const room = view.part("room");
			expect(room?.hidden).toBe(false);
			expect(room?.style.getPropertyValue("--message-log-room")).toBe("300px");
		} finally {
			view.unmount();
		}
	});

	it("places the opening view and asks for the start again when the list binds again", () => {
		const onStart = vi.fn();
		const { view, viewport } = mountLog({ scrollArea: scrollArea({ atStart: true }), onStart });
		try {
			const scrolls = scrollsOf(viewport);
			rowOf(view, "b");
			const list = partOf(view, "list");
			// `mount` binds the list before its rows, so these binds are the ones that see the rows.
			view.api.bindLog(list)();
			view.api.bindLog(list)();
			const opening = { top: 300 - 64, behavior: "instant" };
			expect(scrolls).toStrictEqual([opening, opening]);
			expect(onStart).toHaveBeenCalledTimes(2);
		} finally {
			view.unmount();
		}
	});

	it("waits for the view to have a height before it brings a message into view", async () => {
		const observed: ResizeObserverCallback[] = [];
		class Observer {
			observe = vi.fn();
			unobserve = vi.fn();
			disconnect = vi.fn();
			constructor(onResize: ResizeObserverCallback) {
				observed.push(onResize);
			}
		}
		const shared = globalThis.ResizeObserver;
		vi.stubGlobal("ResizeObserver", Observer);
		const { view, viewport, size } = mountLog();
		try {
			const scrolls = scrollsOf(viewport);
			rowOf(view, "a");
			size.height = 0;
			view.api.scrollToMessage("a");
			expect(scrolls).toStrictEqual([]);
			size.height = 40;
			// The first observer is the one the log's bind made.
			observed[0]?.([], new Observer(vi.fn()));
			await vi.waitFor(() => expect(scrolls).toStrictEqual([{ top: 300, behavior: "instant" }]));
		} finally {
			view.unmount();
			// Not `unstubAllGlobals`, which would also remove the setup's stubs for the tests after this one.
			vi.stubGlobal("ResizeObserver", shared);
		}
	});

	it("lets go of the room through its controller", () => {
		const controller = createMessageLogController();
		const { view, viewport } = mountLog({ controller });
		try {
			scrollsOf(viewport);
			rowOf(view, "a");
			controller.scrollToMessage("a");
			expect(view.state.room).toBe(300);
			controller.leaveAnchor();
			expect(view.state.room).toBe(0);
			expect(view.part("room")?.hidden).toBe(true);
		} finally {
			view.unmount();
		}
	});

	it("asks for the start once for the rows it has, however often the view scrolls there", () => {
		const onStart = vi.fn();
		const { view, viewport } = mountLog({ scrollArea: scrollArea({ atStart: true }), onStart });
		try {
			for (let scroll = 0; scroll < 3; scroll += 1) {
				viewport.dispatchEvent(new Event("scroll"));
			}
			expect(onStart).toHaveBeenCalledOnce();
		} finally {
			view.unmount();
		}
	});

	it("does not ask for the start while the view is away from it", () => {
		const onStart = vi.fn();
		const { view, viewport } = mountLog({ onStart });
		try {
			viewport.dispatchEvent(new Event("scroll"));
			expect(onStart).not.toHaveBeenCalled();
		} finally {
			view.unmount();
		}
	});

	it("stops hearing the viewport when the log leaves", () => {
		const { view, viewport } = mountLog();
		const removed = vi.spyOn(viewport, "removeEventListener");
		view.unmount();
		expect(removed).toHaveBeenCalledWith("scroll", expect.any(Function));
	});

	it("renders on the server", () => {
		expect(checkServer(messageLog, { peek: 64, scrollArea: scrollArea() }, MARKUP)).toContain(
			'role="log"',
		);
	});

	it("has no keys that follow the reading direction", async () => {
		await expect(
			checkDirection(messageLog, { peek: 64, scrollArea: scrollArea() }, MARKUP),
		).rejects.toThrow(/no direction to check/u);
	});
});
