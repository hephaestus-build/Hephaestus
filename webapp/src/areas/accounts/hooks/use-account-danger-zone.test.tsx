// Behavioral tests for the GDPR danger-zone settings (ADR 0017). HTTP is intercepted at the MSW
// boundary; we assert on observable DOM and that the destructive delete is gated behind the typed
// confirmation phrase.

import { Blob as FetchBlob } from "node:buffer";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
	act,
	fireEvent,
	render,
	renderHook,
	screen,
	waitFor,
	within,
} from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, assert, beforeEach, describe, expect, it, vi } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { currentUser, exportReady } from "@/mocks/fixtures/auth";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import {
	clearAccountDeletedNotice,
	recentAccountDeletionNotice,
} from "@/runtime/auth/account-deleted-notice";
import { AuthProvider } from "@/runtime/auth/AuthContext";

import { DangerZoneSection } from "@/areas/accounts/settings/DangerZoneSection";
import { ToastHost } from "@/components/ui/ToastHost";

import { useAccountDangerZone } from "./use-account-danger-zone";

/** The settings page's wiring of the Danger zone: the hook reads and writes, the section shows. */
function DangerZone({ onAccountDeleted }: { onAccountDeleted: () => void }) {
	return <DangerZoneSection {...useAccountDangerZone({ onAccountDeleted })} />;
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

function captureExportDownloads() {
	const createObjectURL = vi.fn<typeof URL.createObjectURL>(() => "blob:account-export");
	vi.stubGlobal(
		"URL",
		class extends URL {
			static override createObjectURL = createObjectURL;
			static override revokeObjectURL = vi.fn<typeof URL.revokeObjectURL>();
		},
	);
	const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(vi.fn());
	return { createObjectURL, click };
}

describe("useAccountDangerZone — data export", () => {
	afterEach(() => {
		vi.useRealTimers();
		vi.restoreAllMocks();
		vi.unstubAllGlobals();
	});

	it.each([403, 500])("reports a refused download (%i) without saving a file", async (status) => {
		const { createObjectURL } = captureExportDownloads();
		server.use(
			http.get("*/user/exports/:id", () => HttpResponse.json(exportReady)),
			http.get("*/user/exports/:id/download", () => new HttpResponse(null, { status })),
		);
		renderWithClient(
			<>
				<DangerZone onAccountDeleted={vi.fn()} />
				<ToastHost />
			</>,
		);
		fireEvent.click(screen.getByRole("button", { name: /Request export/u }));
		const download = await screen.findByRole<HTMLButtonElement>("button", { name: /Download/u });
		fireEvent.click(download);
		await screen.findByText("We could not download your export. Try again.");
		expect(createObjectURL).not.toHaveBeenCalled();
		await waitFor(() => expect(download.disabled).toBe(false));
	});

	it("can download the export after a failed attempt", async () => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
		// Node's fetch returns its own Blob; a browser uses the same Blob for fetch and the page.
		vi.stubGlobal("Blob", FetchBlob);
		const { createObjectURL, click } = captureExportDownloads();
		server.use(
			http.get("*/user/exports/:id", () => HttpResponse.json(exportReady)),
			http.get("*/user/exports/:id/download", () => new HttpResponse(null, { status: 500 })),
		);
		renderWithClient(
			<>
				<DangerZone onAccountDeleted={vi.fn()} />
				<ToastHost />
			</>,
		);
		fireEvent.click(screen.getByRole("button", { name: /Request export/u }));
		const download = await screen.findByRole<HTMLButtonElement>("button", { name: /Download/u });
		fireEvent.click(download);
		await screen.findByText("We could not download your export. Try again.");
		await waitFor(() => expect(download.disabled).toBe(false));
		const payload = { account: { id: currentUser.id } };
		server.use(http.get("*/user/exports/:id/download", () => HttpResponse.json(payload)));
		fireEvent.click(download);
		await waitFor(() => expect(createObjectURL).toHaveBeenCalledOnce());
		expect(click).toHaveBeenCalledOnce();
		const savedCall = createObjectURL.mock.calls.at(0);
		assert(savedCall);
		const [file] = savedCall;
		assert(file instanceof FetchBlob);
		await expect(file.text()).resolves.toBe(JSON.stringify(payload));
		await waitFor(() => expect(download.disabled).toBe(false));
	});

	it("requests an export, polls PENDING -> READY, then surfaces a Download affordance", async () => {
		// `shouldAdvanceTime` lets MSW's promise-based responses keep resolving while we still
		// control the 2s `refetchInterval` poll deterministically (no real wall-clock wait).
		vi.useFakeTimers({ shouldAdvanceTime: true });
		renderWithClient(<DangerZone onAccountDeleted={vi.fn()} />);

		fireEvent.click(screen.getByRole("button", { name: /Request export/u }));

		// First status poll returns PENDING; the in-progress copy proves we're polling.
		await waitFor(() => screen.getByText(/Preparing your export/iu));

		// Drive the 2s poll interval forward; the next poll lands READY.
		await act(async () => vi.advanceTimersByTimeAsync(2000));

		await waitFor(() => screen.getByRole("button", { name: /Download/u }));
		screen.getByText(/ready to download/iu);
	});
});

describe("useAccountDangerZone — records delivered for an access request", () => {
	const delivery = {
		id: "11111111-1111-1111-1111-111111111111",
		deliveredAt: "2026-11-30T10:00:00Z",
		expiresAt: "2026-12-02T10:00:00Z",
	};

	afterEach(() => {
		vi.restoreAllMocks();
		vi.unstubAllGlobals();
	});

	it("lists a delivery and saves its records as a file", async () => {
		vi.stubGlobal("Blob", FetchBlob);
		const { createObjectURL, click } = captureExportDownloads();
		const payload = { stores: { slack_message: [] } };
		server.use(
			http.get("*/user/person-data-deliveries", () => HttpResponse.json([delivery])),
			http.get("*/user/person-data-deliveries/:id/download", () =>
				HttpResponse.json(payload, {
					headers: {
						"Content-Disposition": `attachment; filename="hephaestus-records-${delivery.id}.json"`,
					},
				}),
			),
		);
		renderWithClient(<DangerZone onAccountDeleted={vi.fn()} />);

		fireEvent.click(await screen.findByRole("button", { name: "Download records" }));

		await waitFor(() => expect(createObjectURL).toHaveBeenCalledOnce());
		const savedCall = createObjectURL.mock.calls.at(0);
		assert(savedCall);
		const [file] = savedCall;
		assert(file instanceof FetchBlob);
		await expect(file.text()).resolves.toBe(JSON.stringify(payload));
		// The file takes the name that the server gives it.
		expect(click.mock.contexts.at(0)).toHaveProperty(
			"download",
			`hephaestus-records-${delivery.id}.json`,
		);
	});

	it("says that an ended delivery is gone, and saves nothing", async () => {
		const { createObjectURL } = captureExportDownloads();
		server.use(
			http.get("*/user/person-data-deliveries", () => HttpResponse.json([delivery])),
			http.get("*/user/person-data-deliveries/:id/download", () =>
				HttpResponse.json({ status: 404, detail: "gone" }, { status: 404 }),
			),
		);
		renderWithClient(
			<>
				<DangerZone onAccountDeleted={vi.fn()} />
				<ToastHost />
			</>,
		);

		fireEvent.click(await screen.findByRole("button", { name: "Download records" }));

		await screen.findByText(
			"These records are no longer available. Ask your privacy contact to deliver them again.",
		);
		expect(createObjectURL).not.toHaveBeenCalled();
	});

	it("shows nothing when no records were delivered", async () => {
		renderWithClient(<DangerZone onAccountDeleted={vi.fn()} />);
		await screen.findByRole("button", { name: /Request export/u });
		expect(screen.queryByRole("heading", { name: "Records for your access request" })).toBeNull();
	});
});

/** The trigger button (collapsed) is labelled "Delete account"; opening reveals the confirm input. */
function openDeleteDialog() {
	fireEvent.click(screen.getByRole("button", { name: "Delete account" }));
}

function problem(status: number, type: string) {
	return HttpResponse.json(
		{ status, type },
		{ status, headers: { "Content-Type": "application/problem+json" } },
	);
}

async function submitDelete(answer: () => Response) {
	clearAccountDeletedNotice();
	const onAccountDeleted = vi.fn();
	server.use(http.delete("*/user", answer));

	renderWithClient(
		<>
			<DangerZone onAccountDeleted={onAccountDeleted} />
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

describe("useAccountDangerZone — account deletion", () => {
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
		const { result } = renderHook(() => useAccountDangerZone({ onAccountDeleted: vi.fn() }), {
			wrapper: ({ children }) => (
				<QueryClientProvider client={queryClient}>
					<AuthProvider>{children}</AuthProvider>
				</QueryClientProvider>
			),
		});

		await waitFor(() =>
			expect(result.current.deletion.solelyOwned).toStrictEqual({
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
		renderWithClient(<DangerZone onAccountDeleted={vi.fn()} />);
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
		renderWithClient(<DangerZone onAccountDeleted={vi.fn()} />);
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

		renderWithClient(<DangerZone onAccountDeleted={onAccountDeleted} />);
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
		expect(screen.queryByText("We could not delete your account. Try again.")).toBeNull();
		expect(recentAccountDeletionNotice()).toBe("account-erasure-pending");
	});

	it("keeps the session when the server refuses because a copy is in progress", async () => {
		const onAccountDeleted = await submitDelete(() => problem(409, "about:blank"));
		await screen.findByText("We could not delete your account. Try again.");
		expect(onAccountDeleted).not.toHaveBeenCalled();
		expect(recentAccountDeletionNotice()).toBeUndefined();
	});

	it("keeps the session when the server returns an unrelated 503", async () => {
		const onAccountDeleted = await submitDelete(() => problem(503, "about:blank"));
		await screen.findByText("We could not delete your account. Try again.");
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

		renderWithClient(<DangerZone onAccountDeleted={onAccountDeleted} />);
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
		expect(ask.textContent).toContain("sign-in from the last 5 minutes");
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

		renderWithClient(<DangerZone onAccountDeleted={onAccountDeleted} />);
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
