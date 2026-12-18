import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { UpdateUserSettings } from "@/api/types.gen";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings"), ROUTE_RENDER_WAIT.timeout);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	toast.dismiss();
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

describe("practice feedback in User settings", () => {
	it.each([
		{ status: 200, checked: false, errors: 0 },
		{ status: 500, checked: true, errors: 1 },
	])(
		"keeps the feedback choice until the server confirms the save ($status)",
		async ({ status, checked, errors }) => {
			const user = userEvent.setup();
			let settings = {
				practiceFeedbackDeliveryEnabled: true,
				timeZone: "Asia/Tokyo",
			};
			const response = deferred();
			const writes: unknown[] = [];
			server.use(
				http.get("*/user/settings", () => HttpResponse.json(settings)),
				http.post<PathParams, UpdateUserSettings>("*/user/settings", async ({ request }) => {
					writes.push(await request.json());
					await response.promise;
					settings = { ...settings, practiceFeedbackDeliveryEnabled: checked };
					return HttpResponse.json(settings, { status });
				}),
			);
			renderRouteAt("/settings");

			const toggle = await screen.findByRole(
				"switch",
				{ name: "Comments on your work" },
				ROUTE_RENDER_WAIT,
			);
			try {
				await user.click(toggle);
				await waitFor(() =>
					expect(writes).toStrictEqual([{ practiceFeedbackDeliveryEnabled: false }]),
				);
				expect(toggle.getAttribute("aria-checked")).toBe("true");
				expect(toggle.getAttribute("aria-busy")).toBe("true");
				expect(toggle.getAttribute("aria-disabled")).not.toBe("true");
			} finally {
				response.resolve();
			}

			await waitFor(() => expect(toggle.getAttribute("aria-busy")).toBe("false"));
			await waitFor(() =>
				expect(screen.queryAllByText("We could not update your settings. Try again.")).toHaveLength(
					errors,
				),
			);
			expect(toggle.getAttribute("aria-checked")).toBe(String(checked));
			expect(writes).toHaveLength(1);
			expect(screen.getByRole("combobox", { name: "Time zone" }).textContent).toContain(
				"Asia/Tokyo",
			);
		},
	);
});
