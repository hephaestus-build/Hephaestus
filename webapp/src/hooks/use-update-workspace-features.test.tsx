import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { expect, it, vi } from "vitest";

import type { Workspace, WorkspaceListItem } from "@tumaet/hephaestus-sdk/generated/types.gen";
import type * as ReactQueryGen from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import {
	getWorkspaceQueryKey,
	listWorkspacesQueryKey,
	updateFeaturesMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { type Deferred, deferred } from "@/test/async";

import { useUpdateWorkspaceFeatures } from "./use-update-workspace-features";

vi.mock("@tumaet/hephaestus-ui/query/@tanstack/react-query.gen", async (importOriginal) => {
	const actual = await importOriginal<typeof ReactQueryGen>();
	return {
		...actual,
		updateFeaturesMutation: vi.fn(),
	};
});

const workspace: WorkspaceListItem = {
	accountLogin: "acme",
	createdAt: new Date("2026-01-01"),
	displayName: "Acme",
	id: 1,
	practicesEnabled: false,
	publishesPublicActivity: false,
	linkHosts: [],
	status: "ACTIVE",
	workspaceSlug: "acme",
	workspaceAddress: "https://hephaestus.build/w/acme",
};

const detail: Workspace = {
	...workspace,
	gitlabWebhookRegistered: false,
	hasPersonalAccessToken: false,
	hasSlackToken: false,
	practiceReviewEventEnabled: true,
	practiceReviewRequestEnabled: true,
	publicActivityEnabled: false,
	teamMentorEnabled: false,
	updatedAt: workspace.createdAt,
};
const updated = { ...detail, practicesEnabled: true, practiceReviewEventEnabled: false };

function wrapper(queryClient: QueryClient) {
	return function QueryWrapper({ children }: { children: ReactNode }) {
		return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
	};
}

it.each([
	{
		status: "success",
		saved: updated,
		finish: (request: Deferred<Workspace>) => request.resolve(updated),
	},
	{
		status: "error",
		saved: detail,
		finish: (request: Deferred<Workspace>) => request.reject(new Error("rejected")),
	},
])(
	"shares only confirmed workspace features with the list cache ($status)",
	async ({ status, saved, finish }) => {
		const queryClient = new QueryClient({
			defaultOptions: { mutations: { retry: false }, queries: { retry: false } },
		});
		const queryKey = listWorkspacesQueryKey();
		const detailKey = getWorkspaceQueryKey({ path: { workspaceSlug: "acme" } });
		queryClient.setQueryData(queryKey, [workspace]);
		queryClient.setQueryData(detailKey, detail);
		const request = deferred<Workspace>();
		const save = vi.fn(async () => request.promise);
		vi.mocked(updateFeaturesMutation).mockReturnValue({ mutationFn: save });
		const { result } = renderHook(
			() =>
				useUpdateWorkspaceFeatures("acme", {
					success: "Updated",
					error: "Failed",
				}),
			{ wrapper: wrapper(queryClient) },
		);

		act(() => {
			result.current.mutate({
				path: { workspaceSlug: "acme" },
				body: {
					practicesEnabled: true,
					practiceReviewEventEnabled: false,
				},
			});
		});

		try {
			await waitFor(() => expect(save).toHaveBeenCalledOnce());
			expect(queryClient.getQueryData(queryKey)).toStrictEqual([workspace]);
			expect(queryClient.getQueryData(detailKey)).toStrictEqual(detail);
		} finally {
			finish(request);
		}

		await waitFor(() => expect(result.current.status).toBe(status));
		const cached = queryClient.getQueryData<WorkspaceListItem[]>(queryKey);
		expect(cached).toStrictEqual([{ ...workspace, practicesEnabled: saved.practicesEnabled }]);
		expect(cached?.[0]).not.toHaveProperty("practiceReviewEventEnabled");
		expect(queryClient.getQueryData(detailKey)).toStrictEqual(saved);
	},
);
