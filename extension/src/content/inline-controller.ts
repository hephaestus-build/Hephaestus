import { browser } from "@wxt-dev/browser";
import type { ContentScriptContext } from "wxt/utils/content-script-context";
import {
	createShadowRootUi,
	type ShadowRootContentScriptUi,
} from "wxt/utils/content-script-ui/shadow-root";

import {
	findReportSlot,
	gitLabPageAllowed,
	REPORT_HOST_TAG,
	type ReportSlot,
} from "~/content/anchors";
import { type ReportFrame, renderReport } from "~/content/report-host";
import { DARK_SCHEME_QUERY, providerTheme, THEME_ATTRIBUTES } from "~/content/theme";
import {
	type FramePalette,
	type FrameProvider,
	frameToPageSchema,
	isDarkPalette,
	OPEN_PARAMETER,
	type PageToFrame,
	PROVIDER_PARAMETER,
	THEME_PARAMETER,
} from "~/shared/frame-messages";
import { parseWorkPage, type WorkPageProvider } from "~/shared/work-url";
import reportCss from "~/content/report.css?inline";

/**
 * How long the frame has to say it is ready before the report shows the generic failure line. A frame
 * that never loads (something else on the page replaced its document, say) must not leave an empty
 * box that looks like an answer.
 */
export const FRAME_READY_BUDGET_MS = 10_000;

/**
 * The origin the inline page runs at. The frame is loaded from the per-session dynamic URL, but its
 * document belongs to the extension's own origin, which is what `event.origin` reports and what a
 * `postMessage` must target — and which no page can post from.
 */
function frameOrigin(): string {
	return `chrome-extension://${browser.runtime.id}`;
}

function frameProvider(provider: WorkPageProvider): FrameProvider {
	return provider === "GITHUB" ? "github" : "gitlab";
}

function sendTheme(iframe: HTMLIFrameElement, theme: FramePalette): void {
	const message: PageToFrame = { type: "hephaestus:theme", theme };
	iframe.contentWindow?.postMessage(message, frameOrigin());
}

/**
 * Marks the host with the provider, its layout and the light or dark family of its palette. The host's
 * styles take the provider's own design tokens, which follow its selected theme by themselves; the
 * family only picks the fallbacks for a provider that has no tokens.
 */
function markHost(
	host: HTMLElement,
	mounted: Pick<Mounted, "provider" | "slot">,
	theme: FramePalette,
) {
	host.dataset.provider = frameProvider(mounted.provider);
	host.dataset.layout = mounted.slot.layout;
	host.dataset.theme = isDarkPalette(theme) ? "dark" : "light";
}

/** Whether two slots put the report in the same place: same parent and neighbour. */
function sameSlot(a: ReportSlot, b: ReportSlot): boolean {
	return a.parent === b.parent && a.before === b.before;
}

interface Mounted {
	key: string;
	provider: WorkPageProvider;
	slot: ReportSlot;
	ui: ShadowRootContentScriptUi<ReportFrame>;
	/** The token this mounting's frame echoes; anything else is a message from an older frame. */
	open: string;
	ready: boolean;
	timer: number;
}

/**
 * Keeps one practice review report in the work's content column while the tab shows a supported
 * piece of work: a generic box with the extension-origin frame in it, which looks the work up as soon
 * as it loads. The box is the same for every page, whatever the answer — not followed, signed out, or
 * a full review — so nothing about the work, the account or the review is ever written into the page.
 *
 * `sync` is idempotent and cheap, because the provider's single-page navigation and its re-renders
 * both call it: other work replaces the report, a replaced or moved slot (the conversation and the
 * diff each have one) re-mounts it, and a page without a slot has none. What the reader had open is
 * the frame's to remember, with the worker, never the page's.
 */
export class InlineController {
	readonly #ctx: ContentScriptContext;
	/** The system preference a page following the system resolves its palette by. */
	readonly #system: MediaQueryList;
	#mounted: Mounted | undefined;
	/** Moves whenever the report that should exist changes; a mount begun under an older one is void. */
	#generation = 0;
	#pending: { key: string; slot: ReportSlot } | undefined;
	/** The address the last sync judged, which may be ahead of a `location` not yet committed. */
	#href = "";

	constructor(ctx: ContentScriptContext) {
		this.#ctx = ctx;
		ctx.addEventListener(window, "message", (event) => {
			this.#onFrameMessage(event);
		});
		// A provider's theme switch applies without a reload, so the report follows it live, and so
		// does a system switch while the page follows the system.
		this.#system = window.matchMedia(DARK_SCHEME_QUERY);
		ctx.addEventListener(this.#system, "change", () => {
			this.#applyTheme();
		});
		const theme = new MutationObserver(() => {
			// Structural observers first invalidate a frame whose host was detached in this turn.
			// Even a same-node reinsert creates a new iframe document, initially at the page's origin.
			queueMicrotask(() => this.#applyTheme());
		});
		theme.observe(document.documentElement, {
			attributes: true,
			attributeFilter: THEME_ATTRIBUTES,
		});
		ctx.onInvalidated(() => {
			theme.disconnect();
			this.#unmount();
		});
	}

	/** A removed host or ancestor destroys its iframe document, even if already reinserted. */
	pageChanged(records: MutationRecord[]): void {
		const host = this.#mounted?.ui.shadowHost;
		if (
			host !== undefined &&
			records.some((record) =>
				[...record.removedNodes].some((node) => node === host || node.contains(host)),
			)
		) {
			this.#unmount();
		}
	}

	/**
	 * @param href The address to judge. A location change is announced by the Navigation API before
	 * the new URL is committed, so its handler passes the destination instead of reading `location`.
	 */
	sync(href: string = location.href): void {
		this.#href = href;
		const page = parseWorkPage(href);
		if (page !== undefined && (page.provider === "GITHUB" || gitLabPageAllowed(document.body))) {
			const slot = findReportSlot(document, page.provider);
			this.#show(page.canonicalUrl, page.provider, slot);
			return;
		}
		this.#unmount();
	}

	/** Keeps the report for `key` in `slot`, or none without a slot. */
	#show(key: string, provider: WorkPageProvider, slot: ReportSlot | undefined): void {
		if (slot === undefined) {
			this.#unmount();
			return;
		}
		const mounted = this.#mounted;
		if (
			mounted !== undefined &&
			mounted.key === key &&
			sameSlot(mounted.slot, slot) &&
			mounted.ui.shadowHost.isConnected
		) {
			return;
		}
		const pending = this.#pending;
		if (pending?.key === key && sameSlot(pending.slot, slot)) {
			return;
		}
		this.#unmount();
		void this.#mount(key, provider, slot);
	}

	/**
	 * Building the shadow root is asynchronous, and the provider can navigate or re-render meanwhile. A
	 * mount superseded by then is dropped rather than attached to the old slot, and the page is judged
	 * afresh.
	 */
	async #mount(key: string, provider: WorkPageProvider, slot: ReportSlot): Promise<void> {
		const generation = this.#generation;
		this.#pending = { key, slot };
		const theme = this.#pageTheme(provider);
		const open = crypto.randomUUID();
		const source = new URL(browser.runtime.getURL("/inline.html"));
		source.searchParams.set(OPEN_PARAMETER, open);
		// The look to paint first; later theme changes arrive as messages.
		source.searchParams.set(PROVIDER_PARAMETER, frameProvider(provider));
		source.searchParams.set(THEME_PARAMETER, theme);
		const ui = await createShadowRootUi<ReportFrame>(this.#ctx, {
			name: REPORT_HOST_TAG,
			position: "inline",
			// `report.css` states the reset itself, with the display a block section needs.
			inheritStyles: true,
			css: reportCss,
			anchor: slot.parent,
			append: (parent, element) => {
				if (slot.before === null) {
					parent.append(element);
				} else {
					slot.before.before(element);
				}
			},
			onMount: (container) => renderReport(container, source.href),
		});
		if (generation !== this.#generation) {
			return;
		}
		this.#pending = undefined;
		if (
			!slot.parent.isConnected ||
			(slot.before !== null && slot.before.parentElement !== slot.parent)
		) {
			this.sync(this.#href);
			return;
		}
		ui.mount();
		const timer = this.#ctx.setTimeout(() => {
			if (this.#mounted?.open === open && !this.#mounted.ready) {
				ui.mounted?.fail();
			}
		}, FRAME_READY_BUDGET_MS);
		this.#mounted = { key, provider, slot, ui, open, ready: false, timer };
		markHost(ui.shadowHost, this.#mounted, theme);
	}

	#onFrameMessage(event: MessageEvent): void {
		const mounted = this.#mounted;
		// The origin is the check: only the extension's own frame can post from it, and a page cannot
		// forge it. `event.source` is not compared, because in a content script's isolated world it is
		// not the same object as `iframe.contentWindow`. The token only tells this mounting's frame from
		// an earlier one.
		if (mounted === undefined || event.origin !== frameOrigin()) {
			return;
		}
		const message = frameToPageSchema.safeParse(event.data);
		const frame = mounted.ui.mounted;
		if (!message.success || message.data.open !== mounted.open || frame === undefined) {
			return;
		}
		if (message.data.type === "hephaestus:size") {
			frame.iframe.style.blockSize = `${message.data.height}px`;
		} else {
			if (!mounted.ready) {
				mounted.ready = true;
				clearTimeout(mounted.timer);
				frame.reveal();
			}
			// Not on `load`, which can fire before the frame listens: it posts ready once it does. The
			// URL gave the theme at mounting; every ready, including a document reload, gets it now.
			sendTheme(frame.iframe, this.#pageTheme(mounted.provider));
		}
	}

	#pageTheme(provider: WorkPageProvider): FramePalette {
		return providerTheme(document.documentElement, provider, this.#system.matches);
	}

	#applyTheme(): void {
		const mounted = this.#mounted;
		if (mounted === undefined) {
			return;
		}
		const theme = this.#pageTheme(mounted.provider);
		markHost(mounted.ui.shadowHost, mounted, theme);
		const frame = mounted.ui.mounted;
		if (mounted.ready && frame !== undefined) {
			sendTheme(frame.iframe, theme);
		}
	}

	/** Takes the report out at once: its frame unloads, so nothing keeps asking unseen. */
	#unmount(): void {
		this.#generation += 1;
		this.#pending = undefined;
		const mounted = this.#mounted;
		if (mounted !== undefined) {
			clearTimeout(mounted.timer);
			mounted.ui.remove();
		}
		this.#mounted = undefined;
	}
}
