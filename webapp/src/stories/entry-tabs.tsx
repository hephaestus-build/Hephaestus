import type { Decorator } from "@storybook/react-vite";
import { Link } from "@tanstack/react-router";

import { mentoringEntry } from "@/app/shell/commands/member-pages";
import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import type { NavigationEntry } from "@/domain/navigation/navigation-entry";
import { entryLabel } from "@/domain/navigation/navigation-labels";

/** Mentoring as a member has it: Conversation, Feedback, Goals and Programs. */
export const MENTORING = mentoringEntry({
	workspaceSlug: "acme",
	practicesEnabled: true,
	showConversation: true,
	isAdmin: false,
});

/**
 * Heads a page story with the name and the tabs of its sidebar entry, as the root route does for the
 * page. The story's `router.initialUrl` decides which tab is the current one.
 */
export function asTabOf(entry: NavigationEntry): Decorator {
	const title = entryLabel(entry.id);
	return function AsTab(Story) {
		return (
			<PageSectionContext
				value={{
					title,
					tabs: (
						<LineTabsRail
							render={<nav aria-label={title} />}
							className="justify-start gap-x-4 gap-y-1"
						>
							{entry.pages
								.filter(({ tab }) => tab !== undefined)
								.map(({ id, tab, link }) => (
									<PageTabLink
										key={id}
										page={id}
										render={
											<Link {...link} activeOptions={{ exact: true, includeSearch: false }} />
										}
									>
										{tab}
									</PageTabLink>
								))}
						</LineTabsRail>
					),
				}}
			>
				<Story />
			</PageSectionContext>
		);
	};
}
