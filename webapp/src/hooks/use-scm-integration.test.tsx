import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { expect, it, vi } from "vitest";

import {
	getMemberOnboardingQueryKey,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { Workspace } from "@/api/types.gen";
import { ToastHost } from "@/components/ui/ToastHost";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { AuthProvider } from "@/runtime/auth/AuthContext";
import { useScmIntegration } from "./use-scm-integration";

it("refreshes the repository list and reports the pending copy after monitoring stops", async () => {
	let repositories = ["team/example"];
	const date = new Date("2026-01-01T00:00:00Z");
	const workspace = {
		id: 1,
		kind: "GITHUB",
		accountLogin: "team",
		workspaceAddress: "team",
		workspaceSlug: "test-workspace",
		displayName: "Test workspace",
		status: "ACTIVE",
		gitlabWebhookRegistered: false,
		hasPersonalAccessToken: true,
		hasSlackToken: false,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		teamMentorEnabled: false,
		practicesEnabled: false,
		publicActivityEnabled: false,
		createdAt: date,
		updatedAt: date,
	} satisfies Workspace;
	server.use(
		http.get("*/workspaces/:slug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:slug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/:slug/repositories", () => HttpResponse.json(repositories)),
		http.delete("*/workspaces/:slug/repositories", () => {
			repositories = [];
			return HttpResponse.json(
				{ status: 503, type: problemType("journal-pending") },
				{ status: 503, headers: { "content-type": "application/problem+json" } },
			);
		}),
	);

	const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const invalidate = vi.spyOn(queryClient, "invalidateQueries");
	function Providers({ children }: { children: ReactNode }) {
		return (
			<QueryClientProvider client={queryClient}>
				<AuthProvider>{children}</AuthProvider>
				<ToastHost />
			</QueryClientProvider>
		);
	}

	const { result } = renderHook(() => useScmIntegration("test-workspace"), { wrapper: Providers });
	await waitFor(() =>
		expect(result.current.repositoriesSettingsProps.repositories).toStrictEqual([
			{ nameWithOwner: "team/example" },
		]),
	);

	act(() => result.current.repositoriesSettingsProps.onRemoveRepository("team/example"));

	await screen.findByText("Monitoring stopped. The recovery copy is pending.");
	await waitFor(() =>
		expect(result.current.repositoriesSettingsProps.repositories).toStrictEqual([]),
	);
	// The workspace may have lost its last repository in scope, so Get started reads its setup again.
	expect(invalidate).toHaveBeenCalledWith({
		queryKey: getMemberOnboardingQueryKey({ path: { workspaceSlug: "test-workspace" } }),
	});
});

it("has Get started read the workspace setup and its provider again after GitLab disconnects", async () => {
	const date = new Date("2026-01-01T00:00:00Z");
	const workspace = {
		id: 2,
		kind: "GITLAB",
		accountLogin: "team",
		workspaceAddress: "team",
		workspaceSlug: "gitlab-workspace",
		displayName: "GitLab workspace",
		status: "ACTIVE",
		gitlabWebhookRegistered: false,
		hasPersonalAccessToken: true,
		hasSlackToken: false,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		teamMentorEnabled: false,
		practicesEnabled: false,
		publicActivityEnabled: false,
		createdAt: date,
		updatedAt: date,
	} satisfies Workspace;
	server.use(
		http.get("*/workspaces/:slug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:slug/connections/catalog", () =>
			HttpResponse.json([
				{
					kind: "GITLAB",
					displayName: "GitLab",
					connectable: true,
					connected: true,
					connectionId: 7,
					connectionState: "ACTIVE",
				},
			]),
		),
		http.get("*/workspaces/:slug/connections/:id", () => HttpResponse.json({ id: 7 })),
		http.get("*/workspaces/:slug/connections/:id/sync", () =>
			HttpResponse.json({}, { status: 404 }),
		),
		http.get("*/workspaces/:slug/connections/:id/sync/resources", () => HttpResponse.json([])),
		http.get("*/workspaces/:slug/connections/:id/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 1 }),
		),
		http.get("*/workspaces/:slug/repositories", () => HttpResponse.json([])),
		http.get("*/workspaces/:slug/repositories/stopped", () => HttpResponse.json([])),
		http.get("*/workspaces/:slug/repositories/selection", () =>
			HttpResponse.json({ repositorySelection: "ALL" }),
		),
		http.patch("*/workspaces/:slug/connections/:id/status", () => HttpResponse.json({})),
	);

	const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const invalidate = vi.spyOn(queryClient, "invalidateQueries");
	function Providers({ children }: { children: ReactNode }) {
		return (
			<QueryClientProvider client={queryClient}>
				<AuthProvider>{children}</AuthProvider>
				<ToastHost />
			</QueryClientProvider>
		);
	}

	const { result } = renderHook(() => useScmIntegration("gitlab-workspace"), {
		wrapper: Providers,
	});
	await waitFor(() => expect(result.current.gitLabDisconnectProps).toBeDefined());

	await act(async () => {
		await result.current.gitLabDisconnectProps?.onDisconnect();
	});

	await screen.findByText("GitLab disconnected");
	// Get started names the missing part from the workspace list, so both reads start again.
	expect(invalidate).toHaveBeenCalledWith({
		queryKey: getMemberOnboardingQueryKey({ path: { workspaceSlug: "gitlab-workspace" } }),
	});
	expect(invalidate).toHaveBeenCalledWith({ queryKey: listWorkspacesQueryKey() });
});
