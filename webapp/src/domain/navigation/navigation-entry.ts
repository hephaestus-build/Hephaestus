import type { LinkOptions } from "@tanstack/react-router";

import type { PageId } from "@/domain/navigation/navigation-labels";

/** What everyone in the workspace shares, or the reader's own part of it. */
export type PageView = "yours" | "workspace";

export interface NavigationPage {
	id: PageId;
	link: LinkOptions;
	/** Its name among the tabs of its entry. A page without one is reached from another page or from Search. */
	tab?: string;
	/** Two views of one address, told apart by its `view` search. */
	view?: PageView;
	/** Other words that find the page, also its earlier names. */
	keywords?: readonly string[];
	/**
	 * The page records something when it loads, such as a first read. The sentence says what: a
	 * browser assistant asks the person with it before it follows a link to the page (ADR 0170
	 * decisions 3 and 7). The sidebar entry that opens the page, its tab and its result in Search take
	 * their mark from here.
	 */
	loadWrites?: string;
}

/** One entry of the sidebar with every page behind it. Several pages with a `tab` show as tabs. */
export interface NavigationEntry {
	/** Its icon is the one of this page, and its name is `entryLabel` of it. */
	id: PageId;
	link: LinkOptions;
	pages: readonly NavigationPage[];
}

/** The mark of the entry's link. An entry opens the page that it is named for. */
export function entryConfirm({ id, pages }: NavigationEntry): string | undefined {
	return pages.find((page) => page.id === id)?.loadWrites;
}

/** Asks the router whether the current address is the link's, or below it when `fuzzy`. */
export type MatchLink = (link: LinkOptions, fuzzy: boolean) => boolean;

/** The entry of the current address. The longest address wins, because one entry can lie below another. */
export function currentEntry(
	entries: readonly NavigationEntry[],
	matches: MatchLink,
): NavigationEntry | undefined {
	let found: { entry: NavigationEntry; length: number } | undefined;
	for (const entry of entries) {
		for (const { link } of entry.pages) {
			const length = link.to?.length ?? 0;
			if (length > (found?.length ?? 0) && matches(link, true)) {
				found = { entry, length };
			}
		}
	}
	return found?.entry;
}

/** The route of a page without its trailing slash, as a link names it. */
export const routeOf = (fullPath: string | undefined) => fullPath?.replace(/\/$/u, "");

/** The entry with the page that `route` shows. A page below it, such as one plan, is not one. */
export function currentPage(
	entries: readonly NavigationEntry[],
	route: string | undefined,
	view: PageView | undefined,
): { entry: NavigationEntry; page: NavigationPage } | undefined {
	for (const entry of entries) {
		const page = entry.pages.find(
			(candidate) =>
				candidate.link.to === route && (candidate.view === undefined || candidate.view === view),
		);
		if (page) {
			return { entry, page };
		}
	}
	return undefined;
}
