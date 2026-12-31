import { cn } from "cn";
import type { ReactElement, ReactNode } from "react";

import { TITLE_LINE } from "@/components/patterns/page/PageHeader";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";
import { InlineLink } from "@/components/ui/inline-link";

export interface ConversationTopLineProps {
	/** The way back to the page before. */
	back: ReactNode;
	/**
	 * The workspace of this conversation. The entry in the sidebar stands above the workspace switcher,
	 * and each workspace has its own conversation.
	 */
	workspaceName?: string;
	/** The router link to what Hephaestus did. */
	activityLink: ReactElement;
	/** What a person can do with the whole conversation. */
	menu: ReactNode;
}

/** The first line of the page Ask Hephaestus. */
export function ConversationTopLine({
	back,
	workspaceName,
	activityLink,
	menu,
}: ConversationTopLineProps) {
	return (
		<div className={cn("pt-2", PAGE_GUTTERS)}>
			<div data-title-line className={cn(TITLE_LINE, "justify-between gap-2")}>
				{back}
				<p className="min-w-0 flex-1 truncate text-sm text-muted-foreground">{workspaceName}</p>
				<InlineLink tone="action" size="sm" className="min-h-8" render={activityLink}>
					Activity
				</InlineLink>
				<div className="max-w-sm min-w-0">{menu}</div>
			</div>
		</div>
	);
}
