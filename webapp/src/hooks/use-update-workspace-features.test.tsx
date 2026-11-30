import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { assert, expect, it, vi } from "vitest";

import type * as ReactQueryGen from "@/api/@tanstack/react-query.gen";
import { listWorkspacesQueryKey, updateFeaturesMutation } from "@/api/@tanstack/react-query.gen";
import type { Workspace, WorkspaceListItem } from "@/api/types.gen";
import { deferred } from "@/test/async";

import { useUpdateWorkspaceFeatures } from "./use-update-workspace-features";

vi.mock("@/api/@tanstack/react-query.gen", async (importOriginal) => {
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

function wrapper(queryClient: QueryClient) {
	return function QueryWrapper({ children }: { children: ReactNode }) {
		return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
	};
}

it("keeps saved workspace features through a pending and a failed request", async () => {
	const queryClient = new QueryClient({
		defaultOptions: { mutations: { retry: false }, queries: { retry: false } },
	});
	const queryKey = listWorkspacesQueryKey();
	queryClient.setQueryData(queryKey, [workspace]);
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
	} finally {
		request.reject(new Error("rejected"));
	}

	await waitFor(() => expect(result.current.isError).toBe(true));
	const cached = queryClient.getQueryData<WorkspaceListItem[]>(queryKey);
	assert(cached);
	expect(cached).toStrictEqual([workspace]);
});
