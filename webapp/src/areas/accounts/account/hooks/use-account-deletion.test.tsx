// HTTP is intercepted at the MSW boundary, and the tests read the page.

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, renderHook, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import {
	clearAccountDeletedNotice,
	recentAccountDeletionNotice,
} from "@/runtime/auth/account-deleted-notice";
import { AuthProvider } from "@/runtime/auth/AuthContext";

import { DeleteAccountSetting } from "@/areas/accounts/account/settings/DeleteAccountSetting";
import { ToastHost } from "@/components/ui/ToastHost";

import { useAccountDeletion } from "./use-account-deletion";

/** The wiring of the settings: the hook reads and writes, the row shows. */
function DeleteAccount({ onAccountDeleted }: { onAccountDeleted: () => void }) {
	return <DeleteAccountSetting {...useAccountDeletion({ onAccountDeleted })} />;
}

function renderWithClient(node: ReactNode) {
	const queryClient = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	return render(
		<QueryClientProvider client={queryClient}>
			<AuthProvider>{node}</AuthProvider>
		</QueryClientProvider>,
	);
}

// The hook always reads which workspaces only the reader owns.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("aet")])));
});

/** The trigger button (collapsed) is labelled "Delete account"; opening reveals the confirm input. */
function openDeleteDialog() {
	fireEvent.click(screen.getByRole("button", { name: "Delete account" }));
}

function problem(status: number, type: string, detail?: string) {
	return HttpResponse.json(
		{ status, type, detail },
		{ status, headers: { "Content-Type": "application/problem+json" } },
	);
}

async function submitDelete(answer: () => Response) {
	clearAccountDeletedNotice();
	const onAccountDeleted = vi.fn();
	server.use(http.delete("*/user", answer));

	renderWithClient(
		<>
			<DeleteAccount onAccountDeleted={onAccountDeleted} />
			<ToastHost />
		</>,
	);
	openDeleteDialog();
	const dialog = await screen.findByRole("alertdialog");
	const confirmButton = within(dialog).getByRole<HTMLButtonElement>("button", {
		name: "Delete account",
	});
	fireEvent.change(within(dialog).getByLabelText("Confirmation phrase"), {
		target: { value: "delete my account" },
	});
	await waitFor(() => expect(confirmButton.disabled).toBe(false));
	fireEvent.click(confirmButton);
	return onAccountDeleted;
}

describe("useAccountDeletion", () => {
	afterEach(clearAccountDeletedNotice);

	it("names the workspaces that only the reader owns, and which of them open their members", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("aet", { onlyOwner: true }),
					workspaceListItem("closed", { id: 2, onlyOwner: true, status: "SUSPENDED" }),
					workspaceListItem("shared", { id: 3 }),
				]),
			),
		);
		const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const { result } = renderHook(() => useAccountDeletion({ onAccountDeleted: vi.fn() }), {
			wrapper: ({ children }) => (
				<QueryClientProvider client={queryClient}>
					<AuthProvider>{children}</AuthProvider>
				</QueryClientProvider>
			),
		});

		await waitFor(() =>
			expect(result.current.solelyOwned).toStrictEqual({
				status: "ready",
				items: [
					{ slug: "aet", name: "aet", membersOpen: true },
					{ slug: "closed", name: "closed", membersOpen: false },
				],
			}),
		);
	});

	it("says that it could not check the workspaces, and still deletes the account", async () => {
		const deletions: string[] = [];
		server.use(
			http.get("*/workspaces", () => new HttpResponse(null, { status: 500 })),
			http.delete("*/user", () => {
				deletions.push("user");
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderWithClient(<DeleteAccount onAccountDeleted={vi.fn()} />);
		openDeleteDialog();

		const dialog = within(await screen.findByRole("alertdialog"));
		await dialog.findByText("We could not check which workspaces only you own");
		fireEvent.change(dialog.getByLabelText("Confirmation phrase"), {
			target: { value: "delete my account" },
		});
		fireEvent.click(dialog.getByRole("button", { name: "Delete account" }));

		await waitFor(() => expect(deletions).toStrictEqual(["user"]));
	});

	it("keeps deletion disabled until the exact confirmation phrase is typed", async () => {
		renderWithClient(<DeleteAccount onAccountDeleted={vi.fn()} />);
		openDeleteDialog();

		const dialog = await screen.findByRole("alertdialog");
		const confirmButton = within(dialog).getByRole<HTMLButtonElement>("button", {
			name: "Delete account",
		});
		expect(confirmButton.disabled).toBe(true);

		const input = within(dialog).getByLabelText("Confirmation phrase");
		fireEvent.change(input, { target: { value: "delete my acc" } });
		expect(confirmButton.disabled).toBe(true);

		// Enables only once the phrase matches AND the session (account id) has resolved.
		fireEvent.change(input, { target: { value: "delete my account" } });
		await waitFor(() => expect(confirmButton.disabled).toBe(false));
	});

	it("sends the account id in X-Confirm-Delete and fires onAccountDeleted once confirmed", async () => {
		const onAccountDeleted = vi.fn();
		let sentHeader: string | null = null;
		server.use(
			http.delete("*/user", ({ request }) => {
				// Captured rather than rejected with a 400, so the assertion names the value actually sent.
				sentHeader = request.headers.get("X-Confirm-Delete");
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderWithClient(<DeleteAccount onAccountDeleted={onAccountDeleted} />);
		openDeleteDialog();

		const dialog = await screen.findByRole("alertdialog");
		const confirmButton = within(dialog).getByRole<HTMLButtonElement>("button", {
			name: "Delete account",
		});
		// Padded and mixed-case on purpose: the match trims and ignores case.
		fireEvent.change(within(dialog).getByLabelText("Confirmation phrase"), {
			target: { value: "  Delete My Account  " },
		});
		// Button only enables once the session (account id) has resolved.
		await waitFor(() => expect(confirmButton.disabled).toBe(false));
		fireEvent.click(confirmButton);

		await waitFor(() => expect(onAccountDeleted).toHaveBeenCalledOnce());
		expect(sentHeader).toBe(String(currentUser.id));
	});

	it.each([
		{ status: 202, notice: "account-erasure-needs-admin" },
		{ status: 204, notice: "account-erasure-pending" },
	])("signs out after the server accepts the deletion with $status", async ({ status, notice }) => {
		const onAccountDeleted = await submitDelete(() => new HttpResponse(null, { status }));
		await waitFor(() => expect(onAccountDeleted).toHaveBeenCalledOnce());
		expect(recentAccountDeletionNotice()).toBe(notice);
	});

	it("signs out when only the recovery copy of the accepted deletion is pending", async () => {
		const onAccountDeleted = await submitDelete(() => problem(503, problemType("journal-pending")));
		await waitFor(() => expect(onAccountDeleted).toHaveBeenCalledOnce());
		expect(screen.queryByText("We could not delete your account")).toBeNull();
		expect(recentAccountDeletionNotice()).toBe("account-erasure-pending");
	});

	it("keeps the session and gives the reason when the server refuses the deletion", async () => {
		const onAccountDeleted = await submitDelete(() =>
			problem(409, "about:blank", "Remove the account’s administrator roles first."),
		);
		await screen.findByText("We could not delete your account");
		await screen.findByText("Remove the account’s administrator roles first.");
		expect(onAccountDeleted).not.toHaveBeenCalled();
		expect(recentAccountDeletionNotice()).toBeUndefined();
	});

	it("keeps the session when the server returns an unrelated 503", async () => {
		const onAccountDeleted = await submitDelete(() => problem(503, "about:blank"));
		await screen.findByText("We could not delete your account");
		expect(onAccountDeleted).not.toHaveBeenCalled();
		expect(recentAccountDeletionNotice()).toBeUndefined();
	});

	it("asks for a recent sign-in instead of reporting a failure, and replaces the confirmation", async () => {
		const onAccountDeleted = vi.fn();
		server.use(
			http.delete("*/user", () =>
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

		renderWithClient(<DeleteAccount onAccountDeleted={onAccountDeleted} />);
		openDeleteDialog();
		const dialog = await screen.findByRole("alertdialog");
		const confirmButton = within(dialog).getByRole<HTMLButtonElement>("button", {
			name: "Delete account",
		});
		fireEvent.change(within(dialog).getByLabelText("Confirmation phrase"), {
			target: { value: "delete my account" },
		});
		await waitFor(() => expect(confirmButton.disabled).toBe(false));
		fireEvent.click(confirmButton);

		const ask = await screen.findByRole("dialog", { name: "Confirm access" });
		await within(ask).findByText(/within 5 minutes/u);
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(screen.queryByText(/could not delete your account/u)).toBeNull();
		expect(onAccountDeleted).not.toHaveBeenCalled();
	});

	it("does not call the deletion endpoint when the phrase is wrong (button stays disabled)", async () => {
		const onAccountDeleted = vi.fn();
		let deleteHit = false;
		server.use(
			http.delete("*/user", () => {
				deleteHit = true;
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderWithClient(<DeleteAccount onAccountDeleted={onAccountDeleted} />);
		openDeleteDialog();

		const dialog = await screen.findByRole("alertdialog");
		const input = within(dialog).getByLabelText("Confirmation phrase");
		const confirmButton = within(dialog).getByRole<HTMLButtonElement>("button", {
			name: "Delete account",
		});
		// The phrase, not an unfinished session lookup, must be what blocks deletion.
		fireEvent.change(input, { target: { value: "delete my account" } });
		await waitFor(() => expect(confirmButton.disabled).toBe(false));
		fireEvent.change(input, { target: { value: "nope" } });
		expect(confirmButton.disabled).toBe(true);
		fireEvent.click(confirmButton);

		expect(deleteHit).toBe(false);
		expect(onAccountDeleted).not.toHaveBeenCalled();
	});
});
