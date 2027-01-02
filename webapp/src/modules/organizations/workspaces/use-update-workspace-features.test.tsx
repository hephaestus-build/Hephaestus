import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { expect, it } from "vitest";

import type { Workspace, WorkspaceListItem } from "@/api/types.gen";
import { server } from "@/mocks/server";
import {
	workspaceDetailsOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";
import { deferred } from "@/test/async";

import { useUpdateWorkspaceFeatures } from "./use-update-workspace-features";

const workspace: WorkspaceListItem = {
	accountLogin: "acme",
	createdAt: new Date("2026-01-01"),
	displayName: "Acme",
	id: 1,
	practicesEnabled: false,
	onlyOwner: false,
	role: "MEMBER",
	linkHosts: [],
	sites: [],
	workSources: [],
	activitySources: [],
	status: "ACTIVE",
	workspaceSlug: "acme",
	workspaceAddress: "https://hephaestus.build/w/acme",
};

const detail: Workspace = {
	...workspace,
	hasRoster: true,
	hasScmIdentity: true,
	ownActivitySources: [],
	practiceReviewEventEnabled: true,
	practiceReviewRequestEnabled: true,
	boardReviewsEnabled: false,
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
		answer: () => HttpResponse.json(updated),
	},
	{
		status: "error",
		saved: detail,
		answer: () => HttpResponse.json({ status: 500, detail: "rejected" }, { status: 500 }),
	},
])(
	"shares only confirmed workspace features with the list cache ($status)",
	async ({ status, saved, answer }) => {
		const queryClient = new QueryClient({
			defaultOptions: { mutations: { retry: false }, queries: { retry: false } },
		});
		const { queryKey } = workspaceListOptions();
		const detailKey = workspaceDetailsOptions("acme").queryKey;
		queryClient.setQueryData(queryKey, [workspace]);
		queryClient.setQueryData(detailKey, detail);
		const held = deferred();
		const sent: unknown[] = [];
		server.use(
			http.patch("*/workspaces/acme/features", async ({ request }) => {
				sent.push(await request.json());
				await held.promise;
				return answer();
			}),
		);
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
			await waitFor(() =>
				expect(sent).toStrictEqual([{ practicesEnabled: true, practiceReviewEventEnabled: false }]),
			);
			expect(queryClient.getQueryData(queryKey)).toStrictEqual([workspace]);
			expect(queryClient.getQueryData(detailKey)).toStrictEqual(detail);
		} finally {
			held.resolve();
		}

		await waitFor(() => expect(result.current.status).toBe(status));
		const cached = queryClient.getQueryData<WorkspaceListItem[]>(queryKey);
		expect(cached).toStrictEqual([{ ...workspace, practicesEnabled: saved.practicesEnabled }]);
		expect(cached?.[0]).not.toHaveProperty("practiceReviewEventEnabled");
		expect(queryClient.getQueryData(detailKey)).toStrictEqual(saved);
	},
);
