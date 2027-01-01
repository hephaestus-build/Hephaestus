import { Link, useMatches, useMatchRoute, useParams, useSearch } from "@tanstack/react-router";
import { ListChecks } from "lucide-react";
import type { ReactNode } from "react";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import {
	organizationEntries,
	organizationPage,
	instanceEntries,
	workspaceAdminEntries,
} from "@/app/shell/commands/admin-pages";
import { memberEntries, nonMemberEntries } from "@/app/shell/commands/member-pages";
import { useConversationInNavigation } from "@/app/shell/use-conversation-in-navigation";
import {
	manageSearchOf,
	viewSearchOf,
} from "@/areas/organizations/membership/people/people-address";
import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { type PageSection, PageSectionContext } from "@/components/patterns/page/page-section";
import { ViewManageSwitch } from "@/components/patterns/page/ViewManageSwitch";
import { Button } from "@/components/ui/button";
import {
	currentPage,
	type NavigationEntry,
	type NavigationPage,
	routeOf,
} from "@/domain/navigation/navigation-entry";
import { entryLabel, type PageId, PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { rememberPageView } from "@/domain/navigation/page-view";
import { hasMinimumWorkspaceRole } from "@/domain/workspaces/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * A page that everybody reads and the page where an admin manages the same thing. Both show the
 * switch between them, when the reader's entry has both.
 */
const MANAGED: {
	view: PageId;
	manage: PageId;
	/** What of an address the other page keeps. Each takes the search of the page that is open. */
	kept: { onManage: (viewSearch: unknown) => object; onView: (manageSearch: unknown) => object };
}[] = [
	{ view: "teams", manage: "members", kept: { onManage: manageSearchOf, onView: viewSearchOf } },
];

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

/**
 * Heads a page of a sidebar entry with the entry's name, its tabs, and the switch to the page that
 * manages it.
 */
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
	const hasTabs = page.tab !== undefined && tabs.length > 1;
	const viewManage = viewManageOf(entry, page);
	if (!hasTabs && viewManage === undefined) {
		return undefined;
	}
	const title = entryLabel(entry.id);
	const setup = entry.pages.find(({ id }) =>
		SETUP_PAGES.some((each) => each.setup === id && each.on.includes(page.id)),
	);
	return {
		title,
		tabs: hasTabs ? (
			<LineTabsRail render={<nav aria-label={title} />} className="justify-start gap-x-4 gap-y-1">
				{tabs.map(({ id, tab, link, view, loadWrites }) => (
					<PageTabLink
						key={id}
						page={id}
						render={
							<Link
								{...link}
								data-agent-confirm={loadWrites}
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
		) : null,
		actions:
			viewManage ??
			(setup && (
				<Button variant="outline" size="sm" render={<Link {...setup.link} />}>
					<ListChecks aria-hidden />
					{PAGE_LABELS[setup.id]}
				</Button>
			)),
	};
}

/** The switch, for a reader whose entry holds both pages. An entry without one of them has no switch. */
function viewManageOf(entry: NavigationEntry, page: NavigationPage) {
	const pair = MANAGED.find(({ view, manage }) => view === page.id || manage === page.id);
	const view = entry.pages.find(({ id }) => id === pair?.view);
	const manage = entry.pages.find(({ id }) => id === pair?.manage);
	if (pair === undefined || view === undefined || manage === undefined) {
		return;
	}
	const current = page === view ? "view" : "manage";
	return (
		<ViewManageSwitch
			current={current}
			// The open page keeps its whole address. The other page keeps what both narrow by.
			view={<Link {...view.link} search={current === "view" ? true : pair.kept.onView} />}
			manage={<Link {...manage.link} search={current === "manage" ? true : pair.kept.onManage} />}
		/>
	);
}
