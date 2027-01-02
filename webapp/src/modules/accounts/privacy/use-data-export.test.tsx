// HTTP is intercepted at the MSW boundary, and the tests read the page.

import { Blob as FetchBlob } from "node:buffer";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, assert, describe, expect, it, vi } from "vitest";

import { installSession } from "@/app/access/install-session";
import { currentUser, exportReady } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { AuthProvider } from "@/runtime/auth/AuthContext";

import { ToastHost } from "@/components/ui/ToastHost";
import { ExportDataSetting } from "@/modules/accounts/privacy/ExportDataSetting";

import { useDataExport } from "./use-data-export";

installSession();

/** The wiring of the settings: the hook reads and writes, the row shows. */
function ExportData() {
	return <ExportDataSetting {...useDataExport()} />;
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

describe("useDataExport — data export", () => {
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
				<ExportData />
				<ToastHost />
			</>,
		);
		fireEvent.click(screen.getByRole("button", { name: "Export data" }));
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
				<ExportData />
				<ToastHost />
			</>,
		);
		fireEvent.click(screen.getByRole("button", { name: "Export data" }));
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
		renderWithClient(<ExportData />);

		fireEvent.click(screen.getByRole("button", { name: "Export data" }));

		// First status poll returns PENDING; the in-progress copy proves we're polling.
		await waitFor(() => screen.getByText(/Preparing your export/iu));

		// Drive the 2s poll interval forward; the next poll lands READY.
		await act(async () => vi.advanceTimersByTimeAsync(2000));

		await waitFor(() => screen.getByRole("button", { name: /Download/u }));
		screen.getByText(/ready to download/iu);
	});
});
