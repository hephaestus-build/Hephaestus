import type { ReactNode } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { StickyBar } from "@/components/patterns/page/StickyBar";
import { rendersContent } from "@/lib/react-node";

export interface WorkFrameProps {
	title: string;
	/** The title's id. The title takes focus when the row that opened a level has left the page. */
	headingId?: string;
	/** What narrows the page, at the start of the bar: the tool, the team, the repository. */
	filters?: ReactNode;
	/** The period that the page counts, at the end of the bar, with what acts on it. */
	period?: ReactNode;
	/** One line above the sections about what their numbers rest on. */
	summary?: ReactNode;
	/** The sections. Give a loading, empty or error state the same width as its data. */
	children: ReactNode;
}

/**
 * The head of every work page and the room for its sections: the title with what the route
 * sets beside it (whose work it is), then one bar with the filters and the period. The sections
 * take the full width of the page. On a wide page the bar stays in reach while they scroll. A level
 * opens over the page, so nothing in the page moves or changes its width.
 */
export function WorkFrame({
	title,
	headingId,
	filters,
	period,
	summary,
	children,
}: WorkFrameProps) {
	return (
		<PageLayout className="max-w-none gap-4 @3xl/surface:gap-4">
			<PageHeader title={title} headingId={headingId} />
			<div className="flex min-w-0 flex-col gap-3">
				{[filters, period].some(rendersContent) && (
					// The ground of the bar fades out over 28 px below it. The margin and the gap put
					// the first section under that, so the fade never lies on its title.
					// On a phone the bar takes several lines, so it scrolls away with the page. It then needs
					// no room for the navigation button and starts at the edge of the page.
					<StickyBar className="mb-4 flex flex-wrap items-center gap-x-4 gap-y-2 pb-2 max-md:relative max-md:ps-0">
						{rendersContent(filters) && (
							<div data-slot="work-filters" className="flex min-w-0 flex-wrap items-center gap-2">
								{filters}
							</div>
						)}
						{rendersContent(period) && (
							<div className="flex min-w-0 flex-wrap items-center gap-2 md:ms-auto">{period}</div>
						)}
					</StickyBar>
				)}
				{summary}
				{children}
			</div>
		</PageLayout>
	);
}
