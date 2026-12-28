import { pageIcons } from "@/components/patterns/navigation/page-icons";
import { instanceEntries } from "@/lib/commands/admin-pages";
import type { NavigationEntry } from "@/lib/commands/navigation-entry";
import { reportsWaiting } from "@/lib/commands/reports-waiting";
import { entryLabel, PAGE_LABELS, type PageId } from "@/lib/navigation-labels";

import type { AreaNavigationProps } from "./AreaNavigation";

const LAST_GROUP = "Server";

/** The entries that no group names follow in the last one, so a new page is never left out. */
const GROUPS: readonly { label: string; ids: readonly PageId[] }[] = [
	{ label: PAGE_LABELS["instance-administration"], ids: ["instance-overview", "reports"] },
	{ label: "People and work", ids: ["instance-workspaces", "users"] },
	{ label: "Reviews", ids: ["practice-catalog", "instance-ai-models"] },
];

function groupOf(id: PageId): string {
	return GROUPS.find(({ ids }) => ids.includes(id))?.label ?? LAST_GROUP;
}

/** Instance administration as the groups of the second sidebar. */
export function instanceGroups(
	workspaceSlug: string | undefined,
	waitingReports: number,
	current: (entries: readonly NavigationEntry[]) => NavigationEntry | undefined,
): AreaNavigationProps["groups"] {
	const entries = instanceEntries(workspaceSlug);
	const active = current(entries);
	return [...GROUPS.map(({ label }) => label), LAST_GROUP].map((label) => ({
		label,
		entries: entries
			.filter(({ id }) => groupOf(id) === label)
			.map(({ id, link }) => {
				const Icon = pageIcons[id];
				return {
					id,
					label: entryLabel(id),
					icon: Icon && <Icon aria-hidden />,
					link,
					current: active?.id === id,
					mark:
						id === "reports" && waitingReports > 0
							? { label: reportsWaiting(waitingReports), count: waitingReports }
							: undefined,
				};
			}),
	}));
}
