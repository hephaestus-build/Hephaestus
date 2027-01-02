import { cn } from "cn";
import { type ReactElement, type ReactNode, use } from "react";

import { PageSectionContext } from "@/components/patterns/page/page-section";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";
import { InlineLink } from "@/components/ui/inline-link";
import { entryLabel } from "@/domain/navigation/navigation-labels";

export interface ConversationTopLineProps {
	/** The router link to what Hephaestus did. */
	activityLink: ReactElement;
	/** What a person can do with the whole conversation. */
	menu: ReactNode;
}

/**
 * Heads the conversation as the other tabs of Mentoring are headed, so the title and the tabs stay
 * in place from tab to tab. The conversation fills the window, so it has no page surface to take
 * the insets from.
 */
export function ConversationTopLine({ activityLink, menu }: ConversationTopLineProps) {
	const section = use(PageSectionContext);
	const actions = (
		<>
			<InlineLink tone="action" size="sm" className="min-h-8" render={activityLink}>
				Activity
			</InlineLink>
			<div className="max-w-sm min-w-0">{menu}</div>
		</>
	);
	return (
		<div className={cn("pt-2 md:pt-6 xl:pt-8", PAGE_GUTTERS)}>
			<PageSectionContext value={section && { ...section, actions }}>
				<PageHeader
					title={entryLabel("ask-hephaestus")}
					actions={section === undefined ? actions : undefined}
				/>
			</PageSectionContext>
		</div>
	);
}
