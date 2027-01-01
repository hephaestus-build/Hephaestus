import { Link, useMatches, useMatchRoute, useParams, useSearch } from "@tanstack/react-router";
import { ListChecks } from "lucide-react";
import type { ReactNode } from "react";

import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { type PageSection, PageSectionContext } from "@/components/patterns/page/page-section";
import { Button } from "@/components/ui/button";
import { useConversationInNavigation } from "@/hooks/use-conversation-in-navigation";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { OPENS_CONVERSATION } from "@/lib/agent-confirm";
import {
	organizationEntries,
	organizationPage,
	instanceEntries,
	workspaceAdminEntries,
} from "@/lib/commands/admin-pages";
import { memberEntries, nonMemberEntries } from "@/lib/commands/member-pages";
import { currentPage, type NavigationEntry, routeOf } from "@/lib/commands/navigation-entry";
import { rememberPageView } from "@/lib/commands/page-view";
import { entryLabel, type PageId, PAGE_LABELS } from "@/lib/navigation-labels";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";

/** The page that an admin sets up, and the tabs that offer the way to it. */
const SETUP_PAGES: { setup: PageId; on: readonly PageId[] }[] = [
	{ setup: "practice-setup", on: ["practice-profile", "practices-across-the-workspace"] },
	// Only beside the person's own plans: the other tabs of Mentoring are the person's alone.
	{ setup: "mentoring-plans", on: ["your-mentoring-plans"] },
];

function useNavigationEntries(): NavigationEntry[] {
	const access = useWorkspaceAccess();
	const { hasRole } = useAuth();
	const showConversation = useConversationInNavigation();
	const path = useMatches({ select: (matches) => matches.at(-1)?.fullPath });
	const onInstance = useMatchRoute()({ to: "/admin", fuzzy: true }) !== false;
	if (onInstance) {
		const reader = { isOrganizationAdmin: hasRole("organization_admin") };
		return organizationPage(path ?? "", reader)
			? organizationEntries(access.chromeWorkspaceSlug)
			: instanceEntries(reader, access.chromeWorkspaceSlug);
	}
	const workspace = access.administrationWorkspace ?? access.chromeWorkspace;
	if (workspace?.status === "SUSPENDED") {
		// Only its settings open, so their other tabs would lead back to the same page.
		return [];
	}
	if (access.administrationWorkspaceSlug !== undefined) {
		const workspaceSlug = access.administrationWorkspaceSlug;
		return [
			...nonMemberEntries(workspaceSlug),
			...workspaceAdminEntries({ workspaceSlug, isOwner: false }),
		];
	}
	if (access.chromeWorkspace === undefined) {
		return [];
	}
	const { workspaceSlug, practicesEnabled } = access.chromeWorkspace;
	const isOwner = hasMinimumWorkspaceRole(access.role, "OWNER");
	return [
		...memberEntries({
			workspaceSlug,
			practicesEnabled,
			showConversation,
			isAdmin: access.isAdmin,
		}),
		...(access.isAdmin ? workspaceAdminEntries({ workspaceSlug, isOwner }) : []),
	];
}

/** Heads a page that is one tab of a sidebar entry with the entry's name and tabs. */
export function PageSectionContainer({ children }: { children: ReactNode }) {
	const entries = useNavigationEntries();
	// The matches, not the address: while a page loads, the address is still the page before it.
	const route = useMatches({ select: (matches) => routeOf(matches.at(-1)?.fullPath) });
	const view = useSearch({ strict: false, select: (search) => search.view });
	const found = currentPage(
		entries,
		route,
		view === "yours" || view === "workspace" ? view : undefined,
	);
	const { workspaceSlug } = useParams({ strict: false });
	return (
		<PageSectionContext value={found && sectionOf(found, workspaceSlug)}>
			{children}
		</PageSectionContext>
	);
}

function sectionOf(
	{ entry, page }: NonNullable<ReturnType<typeof currentPage>>,
	workspaceSlug: string | undefined,
): PageSection | undefined {
	const tabs = entry.pages.filter(({ tab }) => tab !== undefined);
	if (page.tab === undefined || tabs.length < 2) {
		return undefined;
	}
	const title = entryLabel(entry.id);
	const setup = entry.pages.find(({ id }) =>
		SETUP_PAGES.some((each) => each.setup === id && each.on.includes(page.id)),
	);
	return {
		title,
		tabs: (
			<LineTabsRail render={<nav aria-label={title} />} className="justify-start gap-x-4 gap-y-1">
				{tabs.map(({ id, tab, link, view }) => (
					<PageTabLink
						key={id}
						page={id}
						render={
							<Link
								{...link}
								data-agent-confirm={id === "ask-hephaestus" ? OPENS_CONVERSATION : undefined}
								// Two views share a path. A search that is not exact lets a filter or a drawer stay open.
								activeOptions={{ exact: view === undefined, includeSearch: view !== undefined }}
								onClick={() => {
									if (view !== undefined && workspaceSlug !== undefined) {
										rememberPageView(workspaceSlug, entry.id, view);
									}
								}}
							/>
						}
					>
						{tab}
					</PageTabLink>
				))}
			</LineTabsRail>
		),
		actions: setup && (
			<Button variant="outline" size="sm" render={<Link {...setup.link} />}>
				<ListChecks aria-hidden />
				{PAGE_LABELS[setup.id]}
			</Button>
		),
	};
}
