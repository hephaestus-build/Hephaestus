import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { toast } from "@/lib/toast";

import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { deferred } from "@/test/async";
import { renderWithRouter } from "@/test/router-harness";

import { WorkspaceDangerZoneSettings } from "@/modules/organizations/workspaces/WorkspaceDangerZoneSettings";

import { useWorkspaceDangerZone } from "./use-workspace-danger-zone";

vi.mock("@/lib/toast", () => ({
	toast: { success: vi.fn(), info: vi.fn(), error: vi.fn() },
}));

const WAIT = { timeout: 8000 };

function membershipHandler(role: "OWNER" | "ADMIN") {
	return http.get("*/workspaces/demo/members/me", () => HttpResponse.json(ownMembership(role)));
}

/** The settings page's wiring of the danger zone: the hook reads and writes, the section shows. */
function DangerZone() {
	const { signInRequest, ...dangerZone } = useWorkspaceDangerZone("demo");
	return (
		<>
			<WorkspaceDangerZoneSettings workspaceSlug="demo" {...dangerZone} />
			{signInRequest.challenge && (
				<p>Sign in again within {signInRequest.challenge.maxAgeSeconds} seconds</p>
			)}
		</>
	);
}

async function renderContainer() {
	const queryClient = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	const rendered = await renderWithRouter(
		<QueryClientProvider client={queryClient}>
			<DangerZone />
		</QueryClientProvider>,
		"/w/demo/admin/settings",
	);
	return { ...rendered, queryClient };
}

function deleteButton() {
	return screen.getByRole("button", { name: /^delete workspace$/iu });
}

/** Waits out the permission check that gates the owner-only control. */
async function findDeleteButton() {
	return screen.findByRole("button", { name: /^delete workspace$/iu }, WAIT);
}

async function openDialog() {
	await findDeleteButton();
	fireEvent.click(deleteButton());
	return screen.findByLabelText(/to confirm/iu);
}

function confirmButton() {
	return within(screen.getByRole("alertdialog")).getByRole("button", {
		name: /^delete workspace$/iu,
	});
}

beforeEach(() => {
	vi.clearAllMocks();
});

describe("useWorkspaceDangerZone", () => {
	it("deletes the workspace and leaves its route", async () => {
		server.use(
			membershipHandler("OWNER"),
			http.delete("*/workspaces/demo", () => new HttpResponse(null, { status: 204 })),
		);
		const { router, queryClient } = await renderContainer();
		queryClient.setQueryData(workspaceListOptions().queryKey, [
			workspaceListItem("demo", { displayName: "Demo" }),
			workspaceListItem("other", { displayName: "Other" }),
		]);

		fireEvent.change(await openDialog(), { target: { value: "demo" } });
		fireEvent.click(confirmButton());

		await waitFor(() => expect(router.state.location.pathname).toBe("/"), WAIT);
		expect(queryClient.getQueryData(workspaceListOptions().queryKey)).toStrictEqual([
			workspaceListItem("other", { displayName: "Other" }),
		]);
		expect(toast.success).toHaveBeenCalledWith("Workspace deleted");
	});

	it.each([
		[
			"202",
			"Hephaestus is still deleting the workspace",
			() => new HttpResponse(null, { status: 202 }),
		],
		[
			"503 journal-pending",
			"Hephaestus accepted the deletion",
			() =>
				HttpResponse.json({ status: 503, type: problemType("journal-pending") }, { status: 503 }),
		],
	])(
		"says after %s that the deletion goes on, and keeps the workspace in the list",
		async (_, title, answer) => {
			server.use(membershipHandler("OWNER"), http.delete("*/workspaces/demo", answer));
			const { router, queryClient } = await renderContainer();
			const workspaces = [workspaceListItem("demo", { displayName: "Demo" })];
			queryClient.setQueryData(workspaceListOptions().queryKey, workspaces);

			fireEvent.change(await openDialog(), { target: { value: "demo" } });
			fireEvent.click(confirmButton());

			await waitFor(() => expect(router.state.location.pathname).toBe("/"), WAIT);
			expect(toast.info).toHaveBeenCalledWith(
				title,
				expect.objectContaining({
					description: "It finishes by itself. You do not have to delete the workspace again.",
				}),
			);
			expect(toast.success).not.toHaveBeenCalled();
			expect(toast.error).not.toHaveBeenCalled();
			expect(queryClient.getQueryData(workspaceListOptions().queryKey)).toStrictEqual(workspaces);
		},
	);

	it("leaves the route when the workspace list has never loaded", async () => {
		server.use(
			membershipHandler("OWNER"),
			http.delete("*/workspaces/demo", () => new HttpResponse(null, { status: 204 })),
		);
		const { router, queryClient } = await renderContainer();

		fireEvent.change(await openDialog(), { target: { value: "demo" } });
		fireEvent.click(confirmButton());

		await waitFor(() => expect(router.state.location.pathname).toBe("/"), WAIT);
		expect(queryClient.getQueryData(workspaceListOptions().queryKey)).toBeUndefined();
	});

	it("keeps the dialog open and surfaces the server reason on failure", async () => {
		server.use(
			membershipHandler("OWNER"),
			http.delete("*/workspaces/demo", () =>
				HttpResponse.json(
					{
						title: "Workspace lifecycle violation",
						detail: "Workspace has an active sync.",
					},
					{ status: 409 },
				),
			),
		);
		await renderContainer();

		fireEvent.change(await openDialog(), { target: { value: "demo" } });
		fireEvent.click(confirmButton());

		await waitFor(
			() =>
				expect(toast.error).toHaveBeenCalledWith("We could not delete the workspace", {
					description: "Workspace has an active sync.",
				}),
			WAIT,
		);
		screen.getByRole("alertdialog");
	});

	it("asks for a recent sign-in instead of reporting a failure, and replaces the confirmation", async () => {
		server.use(
			membershipHandler("OWNER"),
			http.delete("*/workspaces/demo", () =>
				HttpResponse.json(
					{
						status: 403,
						title: "Confirm access",
						detail: "This action requires a recent sign-in.",
						type: problemType("step-up-required"),
						maxAgeSeconds: 300,
					},
					{ status: 403 },
				),
			),
		);
		await renderContainer();

		fireEvent.change(await openDialog(), { target: { value: "demo" } });
		fireEvent.click(confirmButton());

		await screen.findByText("Sign in again within 300 seconds", undefined, WAIT);
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), WAIT);
		expect(toast.error).not.toHaveBeenCalled();
	});

	it("does not guess the role while permissions load", async () => {
		const roleReady = deferred<undefined>();
		server.use(
			http.get("*/workspaces/demo/members/me", async () => {
				await roleReady.promise;
				return HttpResponse.json(ownMembership("OWNER"));
			}),
		);
		await renderContainer();

		expect(screen.queryByText(/only the workspace owner/iu)).toBeNull();
		screen.getByText(/checking your permissions/iu);

		roleReady.resolve(undefined);
		await findDeleteButton();
	});

	it("retries a failed permission check", async () => {
		server.use(
			http.get(
				"*/workspaces/demo/members/me",
				() => HttpResponse.json({ status: 403, detail: "Forbidden" }, { status: 403 }),
				{ once: true },
			),
			http.get("*/workspaces/demo/members/me", () => HttpResponse.json(ownMembership("OWNER"))),
		);
		await renderContainer();

		const retry = await screen.findByRole("button", { name: /^retry$/iu }, WAIT);
		fireEvent.click(retry);

		await findDeleteButton();
		expect(screen.queryByRole("button", { name: /^retry$/iu })).toBeNull();
	});

	it("hides deletion from a non-owner admin", async () => {
		server.use(membershipHandler("ADMIN"));
		await renderContainer();

		await screen.findByText(/only the workspace owner/iu, undefined, WAIT);
		expect(screen.queryByRole("button", { name: /^delete workspace$/iu })).toBeNull();
	});
});
