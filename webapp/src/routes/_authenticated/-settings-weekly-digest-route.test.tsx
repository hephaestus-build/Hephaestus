import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import type {
	UpdateNotificationPreferences,
	UpdateUserSettings,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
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

const preferences = {
	productFeedback: false,
	productFeedbackUpdates: true,
	workspaceAlerts: false,
	emailAvailable: false,
	deliveryConfigured: true,
	weeklyDigest: false,
	weeklyDigestAvailable: true,
	etag: '"0-0-0-0-0-0"',
};

function recordWrites(settings: { practiceFeedbackDeliveryEnabled: boolean; timeZone?: string }) {
	const preferenceWrites: unknown[] = [];
	const settingsWrites: unknown[] = [];
	server.use(
		http.get("*/user/notification-preferences", () => HttpResponse.json(preferences)),
		http.put("*/user/notification-preferences", async ({ request }) => {
			preferenceWrites.push(await request.json());
			return HttpResponse.json({ ...preferences, weeklyDigest: true, etag: '"1"' });
		}),
		http.get("*/user/settings", () => HttpResponse.json(settings)),
		http.post<PathParams, UpdateUserSettings>("*/user/settings", async ({ request }) => {
			const body = await request.json();
			settingsWrites.push(body);
			// The server keeps the saved time zone when the request has none.
			return HttpResponse.json({ ...settings, ...body });
		}),
	);
	return { preferenceWrites, settingsWrites };
}

describe("weekly digest in User settings", () => {
	it("turns the digest on without an email address and takes the browser's time zone for an account without one", async () => {
		const user = userEvent.setup();
		const { preferenceWrites, settingsWrites } = recordWrites({
			practiceFeedbackDeliveryEnabled: true,
		});
		renderRouteAt("/settings");

		const toggle = await screen.findByRole("switch", { name: "Weekly digest" }, ROUTE_RENDER_WAIT);
		expect(toggle.getAttribute("aria-checked")).toBe("false");
		await user.click(toggle);

		await waitFor(() =>
			expect(preferenceWrites).toStrictEqual([
				{
					productFeedback: false,
					productFeedbackUpdates: true,
					workspaceAlerts: false,
					weeklyDigest: true,
				},
			]),
		);
		await waitFor(() =>
			expect(settingsWrites).toStrictEqual([
				{
					practiceFeedbackDeliveryEnabled: true,
					timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
				},
			]),
		);
		await waitFor(() => expect(toggle.getAttribute("aria-checked")).toBe("true"));
	});

	it("keeps the account's own time zone when the digest is turned on", async () => {
		const user = userEvent.setup();
		const { preferenceWrites, settingsWrites } = recordWrites({
			practiceFeedbackDeliveryEnabled: true,
			timeZone: "Asia/Tokyo",
		});
		renderRouteAt("/settings");

		await user.click(
			await screen.findByRole("switch", { name: "Weekly digest" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => expect(preferenceWrites).toHaveLength(1));
		expect(settingsWrites).toStrictEqual([]);
		expect(screen.getByRole("button", { name: "Time zone" }).textContent).toContain("Asia/Tokyo");
	});

	it.each([
		{ status: 200, timeZone: "UTC", errors: 0 },
		{ status: 500, timeZone: "Asia/Tokyo", errors: 1 },
	])(
		"keeps the saved time zone until the server confirms the choice ($status)",
		async ({ status, timeZone, errors }) => {
			vi.useFakeTimers({ shouldAdvanceTime: true });
			onTestFinished(() => {
				vi.useRealTimers();
			});
			const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
			const settings = { practiceFeedbackDeliveryEnabled: true, timeZone: "Asia/Tokyo" };
			let saved = settings;
			recordWrites(settings);
			const response = deferred();
			const writes: unknown[] = [];
			server.use(
				http.get("*/user/settings", () => HttpResponse.json(saved)),
				http.post<PathParams, UpdateUserSettings>("*/user/settings", async ({ request }) => {
					writes.push(await request.json());
					await response.promise;
					saved = { ...settings, timeZone };
					return HttpResponse.json(saved, { status });
				}),
			);
			renderRouteAt("/settings");

			const trigger = await screen.findByRole("button", { name: "Time zone" }, ROUTE_RENDER_WAIT);
			try {
				await user.click(trigger);
				await user.type(await screen.findByRole("combobox", { name: "Search time zones" }), "UTC");
				await user.click(await screen.findByRole("option", { name: "UTC" }));
				await waitFor(() =>
					expect(writes).toStrictEqual([
						{ practiceFeedbackDeliveryEnabled: true, timeZone: "UTC" },
					]),
				);
				await vi.advanceTimersByTimeAsync(1000);
				expect(trigger.textContent).toContain("Asia/Tokyo");
				expect(trigger.hasAttribute("disabled")).toBe(true);
				await user.click(trigger);
				expect(writes).toHaveLength(1);
			} finally {
				response.resolve();
			}
			await waitFor(() => expect(trigger.hasAttribute("disabled")).toBe(false));
			await waitFor(() =>
				expect(screen.queryAllByText("We could not update your settings. Try again.")).toHaveLength(
					errors,
				),
			);
			expect(trigger.textContent).toContain(timeZone);
			expect(writes).toHaveLength(1);
		},
	);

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
			recordWrites(settings);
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
			expect(screen.getByRole("button", { name: "Time zone" }).textContent).toContain("Asia/Tokyo");
		},
	);

	it("leaves the digest off when the server refuses the browser's time zone", async () => {
		const user = userEvent.setup();
		const { preferenceWrites } = recordWrites({ practiceFeedbackDeliveryEnabled: true });
		server.use(
			http.post("*/user/settings", () => HttpResponse.json({ status: 400 }, { status: 400 })),
		);
		renderRouteAt("/settings");

		const toggle = await screen.findByRole("switch", { name: "Weekly digest" }, ROUTE_RENDER_WAIT);
		await user.click(toggle);

		await screen.findByText("We could not update your settings. Try again.");
		expect(preferenceWrites).toStrictEqual([]);
		expect(toggle.getAttribute("aria-checked")).toBe("false");
	});

	it("writes the digest on top of an email choice made just before, under its new version", async () => {
		const user = userEvent.setup();
		let current = { ...preferences, emailAvailable: true };
		const writes: { ifMatch: string | null; body: unknown }[] = [];
		server.use(
			http.get("*/user/notification-preferences", () => HttpResponse.json(current)),
			http.put<PathParams, UpdateNotificationPreferences>(
				"*/user/notification-preferences",
				async ({ request }) => {
					const body = await request.json();
					writes.push({ ifMatch: request.headers.get("If-Match"), body });
					current = { ...current, ...body, etag: `"${writes.length}"` };
					return HttpResponse.json(current);
				},
			),
			http.get("*/user/settings", () =>
				HttpResponse.json({ practiceFeedbackDeliveryEnabled: true, timeZone: "Asia/Tokyo" }),
			),
		);
		renderRouteAt("/settings");

		const alerts = await screen.findByRole(
			"switch",
			{ name: "Workspace connection alerts" },
			ROUTE_RENDER_WAIT,
		);
		await user.click(alerts);
		await waitFor(() => expect(alerts.getAttribute("aria-checked")).toBe("true"));
		await user.click(screen.getByRole("switch", { name: "Weekly digest" }));

		await waitFor(() => expect(writes).toHaveLength(2));
		expect(writes[1]).toStrictEqual({
			ifMatch: '"1"',
			body: {
				productFeedback: false,
				productFeedbackUpdates: true,
				weeklyDigest: true,
				workspaceAlerts: true,
			},
		});
	});

	it("keeps the switch the developer just turned off where no digest is written", async () => {
		const user = userEvent.setup();
		const off = { ...preferences, weeklyDigest: false, weeklyDigestAvailable: false };
		server.use(
			http.get("*/user/notification-preferences", () =>
				HttpResponse.json({ ...off, weeklyDigest: true }),
			),
			http.put("*/user/notification-preferences", () => HttpResponse.json({ ...off, etag: '"1"' })),
			http.get("*/user/settings", () =>
				HttpResponse.json({ practiceFeedbackDeliveryEnabled: true, timeZone: "Asia/Tokyo" }),
			),
		);
		renderRouteAt("/settings");

		const toggle = await screen.findByRole("switch", { name: "Weekly digest" }, ROUTE_RENDER_WAIT);
		await user.click(toggle);

		await waitFor(() => expect(toggle.getAttribute("aria-checked")).toBe("false"));
		expect(screen.getByRole("switch", { name: "Weekly digest" })).toBe(toggle);
		expect(toggle.getAttribute("aria-disabled")).toBe("true");
		expect(document.activeElement).toBe(toggle);
	});

	it("shows nothing about the digest when Hephaestus answers in none of the developer's workspaces", async () => {
		server.use(
			http.get("*/user/notification-preferences", () =>
				HttpResponse.json({ ...preferences, weeklyDigestAvailable: false }),
			),
		);
		renderRouteAt("/settings");

		await screen.findByRole("heading", { name: "Practice feedback" }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("switch", { name: "Comments on your work" })).not.toBeNull();
		expect(screen.queryByRole("switch", { name: "Weekly digest" })).toBeNull();
	});
});
