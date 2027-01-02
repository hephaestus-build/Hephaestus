import {
	adminListWorkspacesOptions,
	getOwnMembershipOptions,
	getWorkspaceJoinLinkOptions,
	getWorkspaceOptions,
	getWorkspaceSupportResourcesOptions,
	listMembershipsInfiniteOptions,
	listMembershipsOptions,
	listWorkspacesOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ListMembershipsData } from "@/api/types.gen";
import { serverUnreachable } from "@/runtime/auth/guard";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";

/** The workspaces that the reader belongs to. */
export const workspaceListOptions = () => listWorkspacesOptions();

export const workspaceDetailsOptions = (workspaceSlug: string) =>
	getWorkspaceOptions({ path: { workspaceSlug } });

/** The reader's own membership. A refusal says that the reader is not a member, so it is not retried. */
export const ownMembershipOptions = (workspaceSlug: string) => ({
	...getOwnMembershipOptions({ path: { workspaceSlug } }),
	staleTime: QUERY_STALE_TIME_MS,
	retry: (failureCount: number, error: unknown) => serverUnreachable(error) && failureCount < 2,
});

export const membersOptions = (workspaceSlug: string, query?: ListMembershipsData["query"]) =>
	listMembershipsOptions({ path: { workspaceSlug }, query });

/** The members of a workspace, page after page. */
export const memberPagesOptions = (workspaceSlug: string, query?: ListMembershipsData["query"]) =>
	listMembershipsInfiniteOptions({ path: { workspaceSlug }, query });

/** Every workspace of the organization, for its admins. */
export const allWorkspacesOptions = () => adminListWorkspacesOptions();

/** The support resources that the workspace saved itself. */
export const supportResourcesOptions = (workspaceSlug: string) =>
	getWorkspaceSupportResourcesOptions({ path: { workspaceSlug } });

/** The link that lets a person join the workspace, for its admins. */
export const joinLinkOptions = (workspaceSlug: string) =>
	getWorkspaceJoinLinkOptions({ path: { workspaceSlug } });
