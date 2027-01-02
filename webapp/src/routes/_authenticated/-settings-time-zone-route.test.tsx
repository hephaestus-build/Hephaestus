import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { UpdateUserSettings } from "@/api/types.gen";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings/general"), ROUTE_RENDER_WAIT.timeout);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	toast.dismiss();
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

function recordWrites(settings: { practiceFeedbackDeliveryEnabled: boolean; timeZone?: string }) {
	const settingsWrites: unknown[] = [];
	server.use(
		http.get("*/user/settings", () => HttpResponse.json(settings)),
		http.patch<PathParams, UpdateUserSettings>("*/user/settings", async ({ request }) => {
			const body = await request.json();
			settingsWrites.push(body);
			return HttpResponse.json({ ...settings, ...body });
		}),
	);
	return settingsWrites;
}

describe("time zone in the settings", () => {
	it("saves the zone that the person picks", async () => {
		const user = userEvent.setup();
		const writes = recordWrites({
			practiceFeedbackDeliveryEnabled: true,
			timeZone: "Europe/Berlin",
		});
		renderRouteAt("/settings/general");

		const trigger = await screen.findByRole("combobox", { name: "Time zone" }, ROUTE_RENDER_WAIT);
		expect(trigger.textContent).toContain("Europe/Berlin");
		await user.click(trigger);
		await user.type(await screen.findByRole("combobox", { name: "Search time zones" }), "Tokyo");
		await user.click(await screen.findByRole("option", { name: "Asia/Tokyo (GMT+9)" }));

		await waitFor(() =>
			expect(writes).toStrictEqual([
				{ practiceFeedbackDeliveryEnabled: true, timeZone: "Asia/Tokyo" },
			]),
		);
	});

	it("shows UTC and writes nothing on load when no zone is saved", async () => {
		const writes = recordWrites({ practiceFeedbackDeliveryEnabled: true });
		renderRouteAt("/settings/general");

		const trigger = await screen.findByRole("combobox", { name: "Time zone" }, ROUTE_RENDER_WAIT);
		expect(trigger.textContent).toContain("UTC");
		expect(writes).toStrictEqual([]);
	});
});
