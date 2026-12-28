import type { QueryClient } from "@tanstack/react-query";
import { z } from "zod";

import { getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import type { Workspace, WorkspaceListItem } from "@/api/types.gen";

import { connectResultSearch } from "./-connect-result-search";

export const scmSearch = z.object({
	cleanupConnection: z.number().int().positive().optional().catch(undefined),
	repository: z.string().min(1).optional().catch(undefined),
	...connectResultSearch,
});

export async function workspaceScmKind({
	context,
	params,
}: {
	context: {
		queryClient: QueryClient;
		workspace?: Pick<WorkspaceListItem, "providerType">;
		administrationWorkspace?: Pick<Workspace, "kind">;
	};
	params: { workspaceSlug: string };
}) {
	const known = context.workspace?.providerType ?? context.administrationWorkspace?.kind;
	if (known !== undefined) {
		return known;
	}
	const details = await context.queryClient
		.query({ ...getWorkspaceOptions({ path: params }), staleTime: "static", retry: false })
		.catch(() => undefined);
	return details?.kind;
}
