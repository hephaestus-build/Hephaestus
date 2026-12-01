import type { RegisteredRouter, RouteIds } from "@tanstack/react-router";

/**
 * The pages that a question to Hephaestus can carry, by route, each with why it shows only the
 * reader's own content and controls (ADR 0170 decision 6). A page that is not here is not
 * attachable. Add a page only when every part about another person carries `data-agent-hidden` and
 * the Hephaestus panel shows there: `-attach-this-page-route.test.tsx` renders each page, finds
 * **Attach this page**, and sweeps it for another person's text.
 *
 * User settings is not here: the panel stays off settings pages (DESIGN.md § Design principles 1).
 */
export const ATTACHABLE_PAGES = {
	"/_authenticated/w/$workspaceSlug/practice-profile":
		"Feedback on the reader's own work and the reader's own answers to it.",
	"/_authenticated/w/$workspaceSlug/feedback/$itemId":
		"The reader's own feedback on one item of their work.",
} as const satisfies Partial<Record<RouteIds<RegisteredRouter["routeTree"]>, string>>;

/** Whether the page with this route id is attachable. */
export function isAttachablePage(routeId: string | undefined): boolean {
	return routeId !== undefined && Object.hasOwn(ATTACHABLE_PAGES, routeId);
}
