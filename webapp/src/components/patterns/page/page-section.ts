import { createContext, type ReactElement, type ReactNode } from "react";

export interface PageSection {
	/** The sidebar entry that the page belongs to. It heads every tab of the entry. */
	title: string;
	/** The links to the entry's pages, with the open one marked. */
	tabs: ReactNode;
	/** What the entry offers on each of its tabs. */
	actions?: ReactElement;
}

/** Set around a page that is one tab of a sidebar entry, for its `PageHeader`. */
export const PageSectionContext = createContext<PageSection | undefined>(undefined);
