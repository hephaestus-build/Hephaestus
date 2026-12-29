import type { Decorator } from "@storybook/react-vite";
import { Link } from "@tanstack/react-router";
import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import type { PageId } from "@/lib/navigation-labels";

/** Page stories have no matched workspace route to supply the section header. */
export function withSettingsTab(active: PageId, workspaceSlug = "acme"): Decorator {
	const entry = workspaceAdminEntries({ workspaceSlug, isOwner: true }).find(
		(row) => row.id === "workspace-settings",
	);
	const title = "Workspace settings";
	const tabs = (
		<LineTabsRail render={<nav aria-label={title} />} className="justify-start gap-x-4 gap-y-1">
			{entry?.pages.map(
				({ id, tab, link }) =>
					tab !== undefined && (
						<PageTabLink
							key={id}
							page={id}
							render={<Link {...link} aria-current={id === active ? "page" : undefined} />}
						>
							{tab}
						</PageTabLink>
					),
			)}
		</LineTabsRail>
	);
	return function SettingsStory(Story) {
		return (
			<PageSectionContext value={{ title, tabs }}>
				<Story />
			</PageSectionContext>
		);
	};
}
