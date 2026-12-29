"use client";

import { definePrimitive } from "@ui-sdk/core";
import { createParts } from "@ui-sdk/react/primitive";

/** Track native fragment links without replacing the browser's history, scroll or focus behavior. */
const sectionIndex = definePrimitive({
	name: "section-index",
	options: {},
	state: (): { current: string | undefined } => ({ current: undefined }),
	api: ({ store }) => ({
		observe(body: HTMLElement) {
			const view = body.ownerDocument.defaultView;
			if (!view) {
				return;
			}
			const update = () => {
				const targets = [...body.children];
				const line = Math.max(96, view.innerHeight / 5);
				const atEnd =
					view.scrollY + view.innerHeight >= body.ownerDocument.documentElement.scrollHeight - 1;
				// Near the end several short sections may be visible and none can reach the reading line.
				const linked = atEnd
					? targets.find(
							(target) =>
								view.location.hash === `#${target.id}` && target.getBoundingClientRect().top >= 0,
						)
					: undefined;
				const last = atEnd && view.scrollY > 0 ? targets.at(-1) : undefined;
				const active =
					linked ??
					last ??
					targets.reverse().find((target) => target.getBoundingClientRect().top <= line) ??
					body.firstElementChild;
				if (store.get().current !== active?.id) {
					store.set({ current: active?.id });
				}
			};
			const observer =
				typeof ResizeObserver === "undefined" ? undefined : new ResizeObserver(update);
			observer?.observe(body);
			view.addEventListener("scroll", update, { passive: true });
			view.addEventListener("hashchange", update);
			view.addEventListener("resize", update);
			update();
			return () => {
				observer?.disconnect();
				view.removeEventListener("scroll", update);
				view.removeEventListener("hashchange", update);
				view.removeEventListener("resize", update);
			};
		},
	}),
	slots: (slot) => ({
		root: slot({}),
		body: slot({ bind: (element, { api }) => api.observe(element) }),
		link: slot<{ targetId: string }>({
			props: { targetId: "string" },
			attrs: ({ current }, { props }) => ({
				href: `#${props.targetId}`,
				"aria-current": current === props.targetId ? "location" : undefined,
			}),
		}),
		current: slot({ state: ({ current }) => ({ current }) }),
	}),
	agent: { actions: [] },
});

const parts = createParts(sectionIndex, { root: "div", body: "div", link: "a", current: "span" });

/**
 * **Use it** to navigate sections of one page. The current link follows the reading position.
 * **Not for** switching panels. Use Tabs when only one panel is visible.
 *
 * Give each direct child of SectionIndexBody a stable ID and tabIndex={-1}.
 * Native links keep fragment URLs, keyboard focus and browser history.
 */
export const SectionIndex = parts.Root;

/** Keep the sections in the same order as their links. */
export const SectionIndexBody = parts.Body;

/** Pass the destination ID without the leading hash. The current link has aria-current="location". */
export const SectionIndexLink = parts.Link;

/** Its children are a function that gets `current`, the ID of the section at the reading position. */
export const SectionIndexCurrent = parts.Current;
