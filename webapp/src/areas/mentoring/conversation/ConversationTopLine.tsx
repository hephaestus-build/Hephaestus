import { cn } from "cn";
import type { ReactNode } from "react";

import { TITLE_LINE } from "@/components/patterns/page/PageHeader";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";

export interface ConversationTopLineProps {
	/** The way back to the page before. */
	back: ReactNode;
	/**
	 * The workspace of this conversation. The entry in the sidebar stands above the workspace switcher,
	 * and each workspace has its own conversation.
	 */
	workspaceName?: string;
	/** What a person can do with the whole conversation. */
	menu: ReactNode;
}

/** The first line of the page Ask Hephaestus. */
export function ConversationTopLine({ back, workspaceName, menu }: ConversationTopLineProps) {
	return (
		<div className={cn("pt-2", PAGE_GUTTERS)}>
			<div data-title-line className={cn(TITLE_LINE, "justify-between gap-2")}>
				{back}
				<p className="min-w-0 flex-1 truncate text-sm text-muted-foreground">{workspaceName}</p>
				<div className="max-w-sm min-w-0">{menu}</div>
			</div>
		</div>
	);
}
