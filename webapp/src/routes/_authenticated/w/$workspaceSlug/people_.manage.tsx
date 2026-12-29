import { createFileRoute, redirect } from "@tanstack/react-router";

import { pageHead } from "@/lib/page-title";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";

import { membersRead, viewOf } from "./-members-read";
import { manageSearch } from "./-people-search";
import { PeopleAdmin } from "./-PeopleAdmin";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people_/manage")({
	head: pageHead("Manage people"),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	validateSearch: manageSearch,
	beforeLoad: async ({ context, params, search }) => {
		if (context.administrationWorkspace === undefined) {
			const membership = await resolveWorkspaceMembership(
				context.queryClient,
				params.workspaceSlug,
			);
			if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
				throw redirect({ to: "/w/$workspaceSlug/people", params, replace: true });
			}
		}
		return { membersSearch: search };
	},
	loader: ({ context, params: { workspaceSlug } }) => {
		const { queryClient, membersSearch } = context;
		if (membersSearch.tree !== true) {
			prefetchPageRead(
				queryClient,
				membersRead(workspaceSlug, viewOf(membersSearch), membersSearch),
			);
		}
	},
	component: PeopleAdmin,
});
