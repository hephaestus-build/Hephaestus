import type { ReactElement, ReactNode } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { StickyBar } from "@/components/patterns/page/StickyBar";
import { rendersContent } from "@/lib/react-node";

export interface WorkPageFrameProps {
	title: string;
	/** The title's id. The title takes focus when the row that opened a level has left the page. */
	headingId?: string;
	/** The pages of the entry, beside the title: Workspace, Yours. */
	pages?: ReactNode;
	/** What applies to the whole page, at the end of the title line: the period, Copy. */
	actions?: ReactElement;
	/** What narrows the page, at the start of the scope line: the Where control. */
	scope?: ReactNode;
	/** The views of the page, on the scope line: Overview, People, Pull requests. */
	tabs?: ReactNode;
	/** The search of the open view, at the end of the scope line. */
	search?: ReactNode;
	/** One line above the content with the numbers of the page, such as a `WorkSummaryLine`. */
	summary?: ReactNode;
	/** What needs the reader, above the view. */
	attention?: ReactNode;
	/** The view. Give its loading, empty and error states the same width as its data. */
	children: ReactNode;
	/** The levels that open over the page: the `WorkLevelStack`. */
	levels?: ReactNode;
}

/**
 * The layout of every work page in three lines: title, scope, numbers. Then the view takes the full
 * width of the page. The scope line stays in reach while the view scrolls. A level opens over the
 * page, so nothing in the page moves or changes its width.
 */
export function WorkPageFrame({
	title,
	headingId,
	pages,
	actions,
	scope,
	tabs,
	search,
	summary,
	attention,
	children,
	levels,
}: WorkPageFrameProps) {
	const hasScopeLine = [scope, tabs, search].some(rendersContent);
	return (
		<>
			<PageLayout className="max-w-none gap-4 @3xl/surface:gap-4">
				<PageHeader title={title} headingId={headingId} status={pages} actions={actions} />
				<div className="flex min-w-0 flex-col gap-3">
					{hasScopeLine && (
						<StickyBar className="flex flex-wrap items-center gap-x-4 gap-y-2 pb-2">
							{scope}
							{tabs}
							{rendersContent(search) && <div className="ms-auto min-w-0">{search}</div>}
						</StickyBar>
					)}
					{summary}
					{attention}
					{children}
				</div>
			</PageLayout>
			{levels}
		</>
	);
}
