import type { ScrollAreaController } from "@ui-sdk/react/scroll-area";

/** How far from the real end of the rows the view may sit and still count as at the end. */
const END_THRESHOLD = 8;

type Listener = () => void;

/** A snapshot that `useSyncExternalStore` reads, replaced only when `equal` says it changed. */
function createStore<T>(initial: T, equal: (a: T, b: T) => boolean, watch?: () => () => void) {
	let value = initial;
	let stopWatching: (() => void) | undefined;
	const listeners = new Set<Listener>();
	return {
		get: () => value,
		set: (next: T) => {
			if (!equal(value, next)) {
				value = next;
				for (const listener of listeners) {
					listener();
				}
			}
		},
		subscribe: (listener: Listener) => {
			if (listeners.size === 0) {
				stopWatching = watch?.();
			}
			listeners.add(listener);
			return () => {
				listeners.delete(listener);
				if (listeners.size === 0) {
					stopWatching?.();
					stopWatching = undefined;
				}
			};
		},
		hasListeners: () => listeners.size > 0,
	};
}

const NONE: readonly string[] = [];
const sameIds = (a: readonly string[], b: readonly string[]) =>
	a.length === b.length && a.every((id, index) => id === b[index]);

const isAnchor = (row: HTMLElement) => Object.hasOwn(row.dataset, "scrollAnchor");

export interface MessageScrollerOptions {
	/** How much of the row above an anchor stays in view when the anchor scrolls near the top. */
	peek: number;
	controller: ScrollAreaController;
}

/**
 * Where the message list of a conversation scrolls to, on top of UI SDK's scroll area: the rows are the
 * children of the content element, the viewport scrolls, and the controller owns the glide to the end.
 *
 * - **Opening.** At the last row that is an anchor, with `peek` of the row above it in view, unless that
 *   row and the rows after it fit in the view: then at the end.
 * - **A new anchor** (a question the reader sent) scrolls to the same place. The spacer, the last child of
 *   the content, gives the answer room to grow into below it. While the anchor holds, a resize puts it
 *   back, until a scroll moves it: by wheel, touch, key, focus or find in page.
 * - **Rows above** (an older page) leave what is on screen where it is.
 * - **A message to bring into view** waits for its row, also before the first page.
 *
 * The scroll is always instant: a page's `scroll-behavior` cannot make it glide.
 */
export function createMessageScroller({ peek, controller }: MessageScrollerOptions) {
	let viewport: HTMLElement | null = null;
	let content: HTMLElement | null = null;
	let spacer: HTMLElement | null = null;
	let spacerHeight = 0;
	let spacerGap = 0;
	let rowCount = 0;
	let firstRow: HTMLElement | null = null;
	let placed = false;
	let anchored: HTMLElement | null = null;
	/** Where the engine last put the anchored row: a scroll that moves it from there is the reader's. */
	let anchorTop = 0;
	let pendingJump: string | null = null;
	let reference: { element: HTMLElement; top: number } | null = null;
	let resizeFrame = 0;
	let visibleFrame = 0;
	const messages = new Map<string, HTMLElement>();
	const visible = new Set<string>();
	const handled = new WeakSet<Element>();
	let intersection: IntersectionObserver | null = null;

	const visibility = createStore<readonly string[]>(NONE, sameIds, () => {
		observeVisibility();
		return stopObservingVisibility;
	});

	const rows = (): HTMLElement[] =>
		content === null
			? []
			: [...content.children].filter(
					(child): child is HTMLElement => child instanceof HTMLElement && child !== spacer,
				);

	/** Where a row's top sits in the viewport, in pixels. */
	const topOf = (element: Element) =>
		viewport === null
			? 0
			: element.getBoundingClientRect().top - viewport.getBoundingClientRect().top;

	/** Where a row's top sits in the scrolled content. */
	const offsetOf = (element: Element) => topOf(element) + (viewport?.scrollTop ?? 0);

	function scrollTo(top: number) {
		const target = Math.max(0, top);
		if (viewport !== null && Math.abs(viewport.scrollTop - target) > 0.5) {
			viewport.scrollTo({ top: target, behavior: "instant" });
		}
	}

	function setSpacer(height: number) {
		const next = Math.max(0, Math.ceil(height));
		if (spacer === null || content === null || next === spacerHeight) {
			return;
		}
		spacerHeight = next;
		spacer.hidden = next === 0;
		spacer.style.height = `${next}px`;
		// The flex gap before the spacer would add to its height.
		spacer.style.marginTop = next > 0 ? `${-spacerGap}px` : "";
	}

	/** The spacer that makes `target` the greatest scroll offset, so that a row can sit that high. */
	const spacerFor = (target: number) =>
		viewport === null ? 0 : target + viewport.clientHeight - (viewport.scrollHeight - spacerHeight);

	/** The first row in view, and where it sits: what an arrival above puts back. */
	function remember() {
		if (viewport === null) {
			return;
		}
		const bounds = viewport.getBoundingClientRect();
		const row = rows().find((candidate) => {
			const rect = candidate.getBoundingClientRect();
			return rect.bottom > bounds.top && rect.top < bounds.bottom;
		});
		reference = row === undefined ? null : { element: row, top: topOf(row) };
	}

	function restore() {
		if (viewport === null || reference === null || !reference.element.isConnected) {
			return;
		}
		const shift = topOf(reference.element) - reference.top;
		if (Math.abs(shift) > 0.5) {
			scrollTo(viewport.scrollTop + shift);
			reference.top = topOf(reference.element);
		}
	}

	/** Puts `row` near the top, with `peek` of the row above it in view, and holds it there. */
	function anchorTo(row: HTMLElement) {
		const target = Math.max(0, offsetOf(row) - peek);
		setSpacer(spacerFor(target));
		anchored = row;
		scrollTo(target);
		anchorTop = topOf(row);
		reference = { element: row, top: anchorTop };
	}

	/**
	 * Lets go of the anchor on a scroll that moved it, unless the view grew and the browser clamped the
	 * offset to the new end. The engine's own scrolls leave the row where `anchorTo` put it, and so does
	 * the browser's scroll anchoring when rows arrive above.
	 */
	function releaseOnScroll() {
		if (anchored === null || viewport === null) {
			return;
		}
		const moved = topOf(anchored) - anchorTop;
		const clamped =
			moved > 0 && viewport.scrollTop >= viewport.scrollHeight - viewport.clientHeight - 1;
		if (Math.abs(moved) > 1 && !clamped) {
			anchored = null;
		}
	}

	function jumpTo(row: HTMLElement) {
		const target = Math.max(0, offsetOf(row));
		anchored = null;
		placed = true;
		setSpacer(spacerFor(target));
		scrollTo(target);
		reference = { element: row, top: topOf(row) };
	}

	/** Lets go of the anchor and the room below it, so that the end is the end of the rows. */
	function leaveAnchor() {
		anchored = null;
		setSpacer(0);
	}

	function place(list: HTMLElement[]) {
		placed = true;
		let anchor: HTMLElement | undefined;
		for (const row of list) {
			if (isAnchor(row)) {
				anchor = row;
			}
		}
		const last = list.at(-1);
		if (
			viewport !== null &&
			anchor !== undefined &&
			last !== undefined &&
			offsetOf(last) + last.getBoundingClientRect().height - offsetOf(anchor) >
				viewport.clientHeight
		) {
			anchorTo(anchor);
		} else {
			leaveAnchor();
			if (viewport !== null) {
				scrollTo(viewport.scrollHeight - viewport.clientHeight);
			}
		}
	}

	function flushJump() {
		const row = pendingJump === null ? undefined : messages.get(pendingJump);
		if (row === undefined) {
			return false;
		}
		pendingJump = null;
		jumpTo(row);
		return true;
	}

	/** The rows changed: places the opening view, a message that waited, a new anchor, or an older page. */
	function contentChanged() {
		if (viewport === null || content === null) {
			return;
		}
		const list = rows();
		const before = rowCount;
		const oldFirst = firstRow;
		rowCount = list.length;
		firstRow = list[0] ?? null;
		if (before === 0) {
			// The rows there at opening are not new anchors.
			for (const row of list) {
				if (isAnchor(row)) {
					handled.add(row);
				}
			}
		}
		if (!flushJump()) {
			if (before === 0) {
				if (!placed && list.length > 0) {
					place(list);
				}
			} else if (oldFirst !== null && list.indexOf(oldFirst) > 0) {
				restore();
			} else {
				const fresh = list.find((row) => isAnchor(row) && !handled.has(row));
				if (fresh !== undefined) {
					handled.add(fresh);
					anchorTo(fresh);
				}
			}
		}
		remember();
	}

	/**
	 * Once the reader has let go of the anchor, the room below the rows shrinks to what the view still
	 * covers, so the end of the area is the end of the rows as soon as the view shows it. It never grows,
	 * so nothing on screen moves. A scroll and a growing answer both call it: an answer that streams on
	 * after the reader scrolled up fires no scroll event.
	 */
	function trim() {
		if (anchored === null && spacerHeight > 0 && viewport !== null) {
			const rowsEnd = viewport.scrollHeight - spacerHeight;
			setSpacer(Math.min(spacerHeight, viewport.scrollTop + viewport.clientHeight - rowsEnd));
		}
	}

	function resized() {
		resizeFrame = 0;
		if (anchored !== null && anchored.isConnected) {
			anchorTo(anchored);
		} else {
			trim();
		}
	}

	const scheduleResize = () => {
		cancelAnimationFrame(resizeFrame);
		resizeFrame = requestAnimationFrame(resized);
	};

	function publishVisible() {
		if (visibleFrame !== 0) {
			return;
		}
		visibleFrame = requestAnimationFrame(() => {
			visibleFrame = 0;
			visibility.set(
				rows().flatMap(({ dataset }) =>
					dataset.messageId !== undefined && visible.has(dataset.messageId)
						? [dataset.messageId]
						: [],
				),
			);
		});
	}

	function observeVisibility() {
		if (viewport === null || intersection !== null || typeof IntersectionObserver === "undefined") {
			return;
		}
		intersection = new IntersectionObserver(
			(entries) => {
				for (const { target, isIntersecting } of entries) {
					const id = target instanceof HTMLElement ? target.dataset.messageId : undefined;
					if (id !== undefined) {
						if (isIntersecting) {
							visible.add(id);
						} else {
							visible.delete(id);
						}
					}
				}
				publishVisible();
			},
			{ root: viewport, rootMargin: `${-peek}px 0px 0px 0px`, threshold: [0, 0.01, 0.5, 1] },
		);
		for (const row of messages.values()) {
			intersection.observe(row);
		}
	}

	function stopObservingVisibility() {
		intersection?.disconnect();
		intersection = null;
		visible.clear();
		cancelAnimationFrame(visibleFrame);
		visibleFrame = 0;
		visibility.set(NONE);
	}

	return {
		/** The part refs: each returns what detaches it. */
		attachViewport: (element: HTMLElement | null) => {
			if (element === null) {
				return;
			}
			viewport = element;
			const observer = new ResizeObserver(scheduleResize);
			observer.observe(element);
			if (visibility.hasListeners()) {
				observeVisibility();
			}
			return () => {
				observer.disconnect();
				stopObservingVisibility();
				cancelAnimationFrame(resizeFrame);
				viewport = null;
			};
		},
		attachContent: (element: HTMLElement | null) => {
			if (element === null) {
				return;
			}
			content = element;
			const mutations = new MutationObserver(contentChanged);
			mutations.observe(element, { childList: true });
			const resize = new ResizeObserver(scheduleResize);
			resize.observe(element);
			return () => {
				mutations.disconnect();
				resize.disconnect();
				content = null;
			};
		},
		attachSpacer: (element: HTMLElement | null) => {
			if (element === null) {
				return;
			}
			spacer = element;
			const gap =
				element.parentElement === null
					? Number.NaN
					: Number.parseFloat(getComputedStyle(element.parentElement).rowGap);
			spacerGap = Number.isFinite(gap) ? gap : 0;
			return () => {
				spacer = null;
				spacerHeight = 0;
			};
		},
		/** Registers a row under its message id, for a jump and for the ids in view. */
		registerMessage: (id: string, element: HTMLElement) => {
			messages.set(id, element);
			intersection?.observe(element);
			return () => {
				if (messages.get(id) === element) {
					messages.delete(id);
				}
				visible.delete(id);
				intersection?.unobserve(element);
				publishVisible();
			};
		},
		/** Rows mounted with the scroller: the refs of the parts have attached by now. */
		contentChanged,
		/** The view scrolled: the anchor may go, another row may be first in view, the room below may shrink. */
		scrolled: () => {
			releaseOnScroll();
			trim();
			remember();
		},
		leaveAnchor,
		visibility,
		/**
		 * Whether the end of the rows was in view before the view lost `shrunk` pixels at its bottom, read
		 * from the layout now: a state written after the shrink would already have the end out of view.
		 */
		endWasInView: (shrunk: number) =>
			viewport !== null &&
			viewport.scrollHeight - spacerHeight - viewport.scrollTop - viewport.clientHeight <=
				shrunk + END_THRESHOLD,
		/** Scrolls to the end of the rows, and lets go of the anchor and the room below it. */
		scrollToEnd: ({ behavior }: { behavior: "instant" | "smooth" }) => {
			leaveAnchor();
			controller.scrollToEnd({ behavior });
		},
		/** Puts a message at the top of the view. Before its row is there, it waits for it. */
		scrollToMessage: (id: string) => {
			const row = messages.get(id);
			if (row === undefined) {
				pendingJump = id;
				placed = true;
			} else {
				pendingJump = null;
				jumpTo(row);
			}
		},
	};
}

export type MessageScrollerEngine = ReturnType<typeof createMessageScroller>;
