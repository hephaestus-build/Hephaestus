import { elements, type PrimitiveContext } from "@ui-sdk/core";
import type { ScrollAreaController } from "@ui-sdk/core/scroll-area";

/** How far from the real end of the rows the view may sit and still count as at the end. */
const END_THRESHOLD = 8;

export interface ScrollAnchorState {
	/** The room below the rows, in pixels, that lets an anchor scroll near the top. */
	room: number;
	/** The flex gap of the log, which the room takes back. */
	gap: number;
}

export interface ScrollAnchorRowProps {
	/** The message id, which keys the row. */
	value: string;
	/** A row that scrolls near the top as it appears, and where the view opens. */
	anchor?: boolean;
}

export interface ScrollAnchorOptions {
	/** The slot of the rows, keyed by message id. */
	slot: string;
	/** How much of the row above an anchor stays in view when the anchor scrolls near the top. */
	peek: number;
	/** The scroll area around the log: it owns the glide to the end and the start and end state. */
	scrollArea: ScrollAreaController;
	/**
	 * Runs when the view is at the start, once for each number of rows, like a virtualizer's `onEnd`:
	 * it asks again only after the rows change, so a list that fits the view does not ask in a loop.
	 */
	onStart?: () => void;
}

interface Row {
	el: HTMLElement;
	key: string;
	props: ScrollAnchorRowProps;
}

const isAnchor = (row: Row) => row.props.anchor === true;

/**
 * Where a message log scrolls to, inside UI SDK's scroll area. Bind the log with `bindLog`; its
 * rows are the parts of `slot`, and the room is the last child of the log.
 *
 * - **Opening.** At the last row that is an anchor, with `peek` of the row above it in view, unless
 *   that row and the rows after it fit in the view: then at the end.
 * - **A new anchor** (a question the reader sent) scrolls to the same place. The room gives the answer
 *   space to grow into below it. While the anchor holds, a resize puts it back, until a scroll moves it.
 * - **Rows above** (an older page) leave what is on screen where it is.
 * - **A message to bring into view** waits for its row, also before the first page.
 * - **A view without height**, such as a hidden one, has nothing to measure: the opening view and a
 *   message to bring into view wait until the view has a height.
 *
 * The scroll is always instant: a page's `scroll-behavior` cannot make it glide.
 */
export function createScrollAnchor(
	context: Pick<PrimitiveContext<object, ScrollAnchorState, string>, "store" | "parts">,
	{ slot, peek, scrollArea, onStart }: ScrollAnchorOptions,
) {
	const { store } = context;
	let viewport: HTMLElement | null = null;
	let rowCount = 0;
	let firstRow: HTMLElement | null = null;
	let placed = false;
	let anchored: HTMLElement | null = null;
	/** Where `anchorTo` last put the anchored row: a scroll that moves it from there is the reader's. */
	let anchorTop = 0;
	let pendingJump: string | null = null;
	let reference: { element: HTMLElement; top: number } | null = null;
	let resizeFrame = 0;
	let startCount = 0;
	const handled = new WeakSet<Element>();

	const rows = (): Row[] => elements<ScrollAnchorRowProps>(context, slot);

	/** A hidden view measures 0 for itself and its rows, so a place read from it is wrong. */
	const hasHeight = () => viewport !== null && viewport.clientHeight > 0;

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

	function setRoom(height: number) {
		const room = Math.max(0, Math.ceil(height));
		if (room !== store.get().room) {
			store.set({ room });
		}
	}

	/** The room that makes `target` the greatest scroll offset, so that a row can sit that high. */
	const roomFor = (target: number) =>
		viewport === null
			? 0
			: target + viewport.clientHeight - (viewport.scrollHeight - store.get().room);

	/** The first row in view, and where it sits: what an arrival above puts back. */
	function remember() {
		if (viewport === null) {
			return;
		}
		const bounds = viewport.getBoundingClientRect();
		const row = rows().find(({ el }) => {
			const rect = el.getBoundingClientRect();
			return rect.bottom > bounds.top && rect.top < bounds.bottom;
		});
		reference = row === undefined ? null : { element: row.el, top: topOf(row.el) };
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
		setRoom(roomFor(target));
		anchored = row;
		scrollTo(target);
		anchorTop = topOf(row);
		reference = { element: row, top: anchorTop };
	}

	/**
	 * Lets go on a scroll that moved the anchor, unless a grown view clamped the offset to its end. Our own
	 * scrolls and the browser's scroll anchoring, which `content-visibility` rows need, leave it in place;
	 * Safari has no scroll anchoring, so there `restore` and the hold do all the work.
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
		setRoom(roomFor(target));
		scrollTo(target);
		reference = { element: row, top: topOf(row) };
	}

	/** Lets go of the anchor and the room below it, so that the end is the end of the rows. */
	function leaveAnchor() {
		anchored = null;
		setRoom(0);
	}

	function place(list: Row[]) {
		placed = true;
		let anchor: HTMLElement | undefined;
		for (const row of list) {
			if (isAnchor(row)) {
				anchor = row.el;
			}
		}
		const last = list.at(-1)?.el;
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

	/** Places the opening view, once there are rows and a view to measure them in. */
	function open(list: Row[]) {
		if (list.length > 0 && hasHeight()) {
			place(list);
			remember();
		}
	}

	function flushJump() {
		const row =
			pendingJump === null || !hasHeight()
				? undefined
				: rows().find(({ key }) => key === pendingJump)?.el;
		if (row === undefined) {
			return false;
		}
		pendingJump = null;
		jumpTo(row);
		return true;
	}

	function reachStart() {
		const count = rows().length;
		if (count !== startCount && scrollArea.isAtStart()) {
			startCount = count;
			onStart?.();
		}
	}

	/** The rows changed: places the opening view, a message that waited, a new anchor, or an older page. */
	function contentChanged() {
		if (viewport === null) {
			return;
		}
		const list = rows();
		const before = rowCount;
		const oldFirst = firstRow;
		rowCount = list.length;
		firstRow = list[0]?.el ?? null;
		if (before === 0 || !placed) {
			// The rows there at opening are not new anchors.
			for (const row of list) {
				if (isAnchor(row)) {
					handled.add(row.el);
				}
			}
		}
		if (!flushJump()) {
			if (!placed) {
				open(list);
			} else if (before === 0) {
				// The view has its place: rows that arrive in an empty list do not move it.
			} else if (oldFirst !== null && list.findIndex(({ el }) => el === oldFirst) > 0) {
				restore();
			} else {
				const fresh = list.find((row) => isAnchor(row) && !handled.has(row.el));
				if (fresh !== undefined) {
					handled.add(fresh.el);
					anchorTo(fresh.el);
				}
			}
		}
		remember();
		reachStart();
	}

	/**
	 * Once the reader has let go of the anchor, the room below the rows shrinks to what the view still
	 * covers, so the end of the area is the end of the rows as soon as the view shows it. It never grows,
	 * so nothing on screen moves. A scroll and a growing answer both call it: an answer that streams on
	 * after the reader scrolled up fires no scroll event.
	 */
	function trim() {
		const { room } = store.get();
		if (anchored === null && room > 0 && viewport !== null) {
			const rowsEnd = viewport.scrollHeight - room;
			setRoom(Math.min(room, viewport.scrollTop + viewport.clientHeight - rowsEnd));
		}
	}

	/** Places or keeps the view: a view without height has no place to read or to keep. */
	function settle() {
		if (hasHeight() && !flushJump()) {
			if (!placed) {
				open(rows());
			} else if (anchored !== null && anchored.isConnected) {
				anchorTo(anchored);
			} else {
				trim();
			}
		}
	}

	function resized() {
		resizeFrame = 0;
		settle();
		reachStart();
	}

	const scheduleResize = () => {
		cancelAnimationFrame(resizeFrame);
		resizeFrame = requestAnimationFrame(resized);
	};

	function scrolled() {
		releaseOnScroll();
		trim();
		remember();
		reachStart();
	}

	return {
		/** Binds the log: watches its rows and sizes, and the scroll area's viewport around it. */
		bindLog: (log: HTMLElement) => {
			viewport = log.closest<HTMLElement>('[data-slot="scroll-area-viewport"]');
			const gap = Number.parseFloat(getComputedStyle(log).rowGap);
			store.set({ gap: Number.isFinite(gap) ? gap : 0 });
			const mutations = new MutationObserver(contentChanged);
			mutations.observe(log, { childList: true });
			const resize = new ResizeObserver(scheduleResize);
			resize.observe(log);
			if (viewport !== null) {
				viewport.addEventListener("scroll", scrolled, { passive: true });
				resize.observe(viewport);
			}
			contentChanged();
			return () => {
				mutations.disconnect();
				resize.disconnect();
				viewport?.removeEventListener("scroll", scrolled);
				cancelAnimationFrame(resizeFrame);
				// A list bound again, after StrictMode, Activity or Suspense, opens like a new one.
				viewport = null;
				rowCount = 0;
				firstRow = null;
				placed = false;
				anchored = null;
				reference = null;
				startCount = 0;
				pendingJump = null;
			};
		},
		leaveAnchor,
		/**
		 * Whether the end of the rows was in view before the view lost `shrunk` pixels at its bottom, read
		 * from the layout now: a state written after the shrink would already have the end out of view.
		 */
		endWasInView: (shrunk: number) =>
			viewport !== null &&
			viewport.scrollHeight - store.get().room - viewport.scrollTop - viewport.clientHeight <=
				shrunk + END_THRESHOLD,
		/** Scrolls to the end of the rows, and lets go of the anchor and the room below it. */
		scrollToEnd: ({ behavior }: { behavior: "instant" | "smooth" }) => {
			leaveAnchor();
			scrollArea.scrollToEnd({ behavior });
		},
		/** Puts a message at the top of the view. Before its row is there, it waits for it. */
		scrollToMessage: (id: string) => {
			const row = hasHeight() ? rows().find(({ key }) => key === id)?.el : undefined;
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

export type ScrollAnchor = ReturnType<typeof createScrollAnchor>;
