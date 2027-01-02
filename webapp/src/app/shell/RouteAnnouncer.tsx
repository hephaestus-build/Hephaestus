import { useRouterState } from "@tanstack/react-router";
import { useEffect, useRef } from "react";

import { pageOf } from "@/modules/platform/navigation/shared/page-view";

/**
 * A single-page app swaps the page without a page load, so a screen reader says nothing when a link
 * is followed. This speaks the new page's title, which `<HeadContent>` has written by the time the
 * route's path has changed. The `view` search names a page of its own, such as the tabs of Work. Any
 * other change of search or hash only reshapes the page the reader is on, so it stays silent, as does
 * the first render, which the browser announces itself.
 *
 * Focus stays where it is: the sidebar and the breadcrumbs outlive the navigation, and pulling
 * focus off them would restart a keyboard user's walk through them on every step.
 */
export function RouteAnnouncer() {
	const page = useRouterState({
		select: ({ resolvedLocation }) => resolvedLocation && pageOf(resolvedLocation),
	});
	const announced = useRef(page);
	const region = useRef<HTMLDivElement>(null);

	useEffect(() => {
		const node = region.current;
		if (page === undefined || node === null) {
			return;
		}
		let frame: number | undefined;
		if (announced.current !== undefined && announced.current !== page) {
			// Cleared first: two pages can share a title, such as two conversations, and VoiceOver
			// skips a live region whose text did not change. Written to the node rather than held in
			// state, since the region exists to be spoken, not rendered.
			node.textContent = "";
			frame = requestAnimationFrame(() => {
				node.textContent = document.title;
			});
		}
		announced.current = page;
		return () => {
			if (frame !== undefined) {
				cancelAnimationFrame(frame);
			}
		};
	}, [page]);

	return <div ref={region} data-slot="route-announcer" aria-live="polite" className="sr-only" />;
}
