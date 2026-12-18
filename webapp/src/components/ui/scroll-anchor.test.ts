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

function rowOf(view: ReturnType<typeof mountLog>["view"], key: string) {
	const row = view.part("row", key);
	if (row === undefined) {
		throw new Error(`The markup has no row ${key}.`);
	}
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
	return { view, viewport };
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

	it("follows the scroll area's start as the view scrolls", () => {
		let atStart = true;
		const { view, viewport } = mountLog({
			scrollArea: { ...createScrollAreaController(), isAtStart: () => atStart },
		});
		try {
			expect(view.state.atStart).toBe(true);
			atStart = false;
			viewport.dispatchEvent(new Event("scroll"));
			expect(view.state.atStart).toBe(false);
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
