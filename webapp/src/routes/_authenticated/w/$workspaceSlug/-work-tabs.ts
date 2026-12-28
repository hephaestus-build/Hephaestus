import type { QueryClient } from "@tanstack/react-query";
import { createElement } from "react";

import { getOpenWorkOptions, getOwnActivityOptions } from "@/api/@tanstack/react-query.gen";
import type { WorkspaceListItem } from "@/api/types.gen";
import { periodFromSearch, periodQuery } from "@/areas/work/activity/activity-period";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { TabView } from "@/components/patterns/page/TabView";
import { workspaceIdentity } from "@/lib/account-name";
import type { PageView } from "@/lib/commands/navigation-entry";
import { lazyComponent } from "@/lib/lazy-component";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

/** The two tabs of Work. Each loads its code only when it opens. */
export const workTabs = {
	yours: lazyComponent(async () => {
		const module = await import("./-YourActivity");
		return module.YourActivity;
	}),
	workspace: lazyComponent(async () => {
		const module = await import("./-WorkspaceActivity");
		return module.WorkspaceActivity;
	}),
};

export function WorkTab({ view }: { view: PageView }) {
	return createElement(TabView, { key: view, tab: workTabs[view] });
}

/** Work that waits for the reader counts even when the period records none of their activity. */
export async function hasOwnWork(
	queryClient: QueryClient,
	workspaceSlug: string,
	workspace: WorkspaceListItem | undefined,
	search: WorkSearch,
) {
	const path = { workspaceSlug };
	const { counts } = await queryClient.query({
		...getOwnActivityOptions({ path, query: periodQuery(periodFromSearch(search)) }),
		retry: false,
	});
	if (Object.values(counts).some((count) => count > 0)) {
		return true;
	}
	const { account } = await queryClient.query(workspaceMembershipQueryOptions(workspaceSlug));
	if (workspaceIdentity(account, workspace?.providerType)?.login === undefined) {
		return false;
	}
	const open = await queryClient.query({ ...getOpenWorkOptions({ path }), retry: false });
	return Object.values(open).some(({ content }) => content.length > 0);
}
