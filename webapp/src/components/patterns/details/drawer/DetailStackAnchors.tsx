import { useRouter, useSearch } from "@tanstack/react-router";
import type { MouseEvent, ReactNode } from "react";

import {
	type DetailStackEntry,
	detailEntryState,
	detailStackKey,
	openInStack,
	stackInSearch,
} from "./detail-stack";

/**
 * `DetailStackLink` for a component that takes a string `href` and renders a plain anchor, such as a
 * tree leaf. `children` gets the address that opens an entry over the current stack. A plain click
 * on one of those anchors opens it inside the app, as the link does; without this the browser would
 * load the whole app again. A modified click still opens the address in a new tab.
 */
export function DetailStackAnchors({
	children,
}: {
	children: (href: (entry: DetailStackEntry) => string) => ReactNode;
}) {
	const router = useRouter();
	const current = useSearch({ strict: false, select: (search) => stackInSearch(search.detail) });

	const href = (entry: DetailStackEntry): string => {
		const { detail } = openInStack(current, detailStackKey(entry));
		const location = router.buildLocation({
			to: ".",
			search: (previous: Record<string, unknown>) => ({ ...previous, detail }),
		});
		return router.history.createHref(location.publicHref);
	};

	const onClick = (event: MouseEvent<HTMLElement>) => {
		if (
			event.defaultPrevented ||
			event.button !== 0 ||
			event.metaKey ||
			event.ctrlKey ||
			event.shiftKey ||
			event.altKey
		) {
			return;
		}
		const anchor = event.target instanceof Element ? event.target.closest("a") : null;
		if (anchor === null || !event.currentTarget.contains(anchor)) {
			return;
		}
		const target = new URL(anchor.href);
		const here = new URL(
			router.history.createHref(router.state.location.publicHref),
			window.location.href,
		);
		if (target.origin !== here.origin || target.pathname !== here.pathname) {
			return;
		}
		// The last level of the address is the entry it opens; the stack is the one in front now.
		const key = stackInSearch(router.options.parseSearch(target.search).detail).at(-1);
		if (key === undefined) {
			return;
		}
		event.preventDefault();
		const { detail, pushed } = openInStack(current, key);
		const keepsEntry = current.at(-1) === key;
		void router.navigate({
			to: ".",
			search: (previous: Record<string, unknown>) => ({ ...previous, detail }),
			state: (previous) => (keepsEntry ? previous : detailEntryState(previous, pushed, false)),
			replace: keepsEntry,
			resetScroll: false,
		});
	};

	return (
		// oxlint-disable-next-line jsx-a11y/click-events-have-key-events, jsx-a11y/no-static-element-interactions -- The click only routes the anchors inside; Enter on an anchor fires the same click, so a key handler would reach nothing new.
		<div onClick={onClick}>{children(href)}</div>
	);
}
