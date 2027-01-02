import { z } from "zod";

import type { PageId } from "@/domain/navigation/navigation-labels";

import type { PageView } from "@/domain/navigation/navigation-entry";

const STORAGE_PREFIX = "hephaestus:page-view:";

const keyOf = (workspaceSlug: string, entry: PageId) =>
	`${STORAGE_PREFIX}${workspaceSlug}:${entry}`;

/** Keeps the tab that the person chose, for the next time they open the entry in this browser. */
export function rememberPageView(workspaceSlug: string, entry: PageId, view: PageView) {
	try {
		window.localStorage.setItem(keyOf(workspaceSlug, entry), view);
	} catch {
		// Without storage, the entry opens as it does the first time.
	}
}

function rememberedPageView(workspaceSlug: string, entry: PageId): PageView | undefined {
	try {
		const stored = window.localStorage.getItem(keyOf(workspaceSlug, entry));
		return stored === "yours" || stored === "workspace" ? stored : undefined;
	} catch {
		return undefined;
	}
}

/**
 * The tab for an address that names none: the last one the person chose, else their own while it
 * holds something. An open level always belongs to an address that names its tab, or to their own.
 */
export async function resolvePageView({
	workspaceSlug,
	entry,
	detail,
	hasOwn,
}: {
	workspaceSlug: string;
	entry: PageId;
	detail: readonly string[] | undefined;
	hasOwn: () => Promise<boolean>;
}): Promise<PageView> {
	if (detail !== undefined && detail.length > 0) {
		return "yours";
	}
	const remembered = rememberedPageView(workspaceSlug, entry);
	if (remembered !== undefined) {
		return remembered;
	}
	// A read that fails says nothing about their work; their own page then shows the failure.
	return (await hasOwn().catch(() => true)) ? "yours" : "workspace";
}

/** `?view=workspace`. The page redirects an address without one to the tab that `resolvePageView` picks. */
export const pageViewSchema = z
	.enum(["yours", "workspace"] satisfies PageView[])
	.optional()
	.catch(undefined);

/** The tab that a parsed address names, before its page has checked the rest of it. */
export function viewOf(search: unknown): PageView | undefined {
	return z.object({ view: pageViewSchema }).safeParse(search).data?.view;
}

/** Names the page of an address: its path, with the tab where one path has two. */
export function pageOf(location: { pathname: string; search: unknown }) {
	const view = viewOf(location.search);
	return view === undefined ? location.pathname : `${location.pathname}?view=${view}`;
}
