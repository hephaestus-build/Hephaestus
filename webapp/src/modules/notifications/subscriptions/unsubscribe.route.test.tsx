import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
} from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/unsubscribe"), ROUTE_RENDER_WAIT.timeout);

const token = "069cc67f-750f-44b8-8808-57c23a2db046";

describe("anonymous email unsubscribe confirmation", () => {
	it("does nothing on GET and sends an anonymous one-click form only after confirmation", async () => {
		const user = userEvent.setup();
		const requests: Request[] = [];
		server.use(
			unauthenticatedUser,
			http.post("*/notifications/unsubscribe/:token", ({ request }) => {
				requests.push(request);
				return HttpResponse.json({ disabled: true });
			}),
		);
		renderRouteAt(`/unsubscribe?token=${token}`);
		const confirm = await screen.findByRole("button", { name: "Unsubscribe" }, ROUTE_RENDER_WAIT);
		expect(requests).toHaveLength(0);
		expect(screen.queryByText(token)).toBeNull();
		confirm.focus();
		await user.keyboard("{Enter}");
		const outcome = await screen.findByRole("heading", { name: "Connection alerts are off" });
		await waitFor(() => expect(document.activeElement).toBe(outcome));
		expect(requests).toHaveLength(1);
		const [request] = requests;
		expect(request?.credentials).toBe("omit");
		expect(request?.headers.has("Referer")).toBe(false);
		expect(request?.headers.has("Authorization")).toBe(false);
		expect(request?.headers.has("X-XSRF-TOKEN")).toBe(false);
		const form = await request?.formData();
		expect(form?.get("List-Unsubscribe")).toBe("One-Click");
	});

	it("requires a fresh confirmation when another unsubscribe link is opened", async () => {
		const user = userEvent.setup();
		let writes = 0;
		server.use(
			http.post("*/notifications/unsubscribe/:token", () => {
				writes += 1;
				return HttpResponse.json({ disabled: true });
			}),
		);
		const { router } = renderRouteAtWithRouter(`/unsubscribe?token=${token}`);
		await user.click(await screen.findByRole("button", { name: "Unsubscribe" }, ROUTE_RENDER_WAIT));
		await screen.findByRole("heading", { name: "Connection alerts are off" });
		await act(async () => {
			await router.navigate({ to: "/unsubscribe", search: { token: "another-capability" } });
		});
		await screen.findByRole("button", { name: "Unsubscribe" });
		expect(writes).toBe(1);
	});

	it("allows an idempotent retry after an unconfirmed failure", async () => {
		const user = userEvent.setup();
		server.use(
			http.post(
				"*/notifications/unsubscribe/:token",
				() => HttpResponse.json({ status: 503 }, { status: 503 }),
				{ once: true },
			),
			http.post("*/notifications/unsubscribe/:token", () => HttpResponse.json({ disabled: true })),
		);
		renderRouteAt(`/unsubscribe?token=${token}`);
		await user.click(await screen.findByRole("button", { name: "Unsubscribe" }, ROUTE_RENDER_WAIT));
		await screen.findByText("We could not confirm the result. You can safely try again.");
		await waitFor(() =>
			expect(screen.getByRole<HTMLButtonElement>("button", { name: "Unsubscribe" }).disabled).toBe(
				false,
			),
		);
		await user.click(screen.getByRole("button", { name: "Unsubscribe" }));
		await screen.findByRole("heading", { name: "Connection alerts are off" });
	});

	it("points to settings when the link did not turn off alerts", async () => {
		const user = userEvent.setup();
		server.use(
			http.post("*/notifications/unsubscribe/:token", () => HttpResponse.json({ disabled: false })),
		);
		renderRouteAt(`/unsubscribe?token=${token}`);
		await user.click(await screen.findByRole("button", { name: "Unsubscribe" }, ROUTE_RENDER_WAIT));
		await screen.findByRole("heading", { name: "This link no longer works" });
		const settings = screen.getByRole("link", { name: "Notification settings" });
		expect(settings.getAttribute("href")).toBe("/settings/notifications");
		expect(screen.queryByRole("button", { name: "Unsubscribe" })).toBeNull();
	});

	it("shows an incomplete-link explanation without offering a mutation", async () => {
		renderRouteAt("/unsubscribe");
		await screen.findByText(
			"Sign in to check your connection alerts in Notification settings.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("button", { name: "Unsubscribe" })).toBeNull();
		expect(screen.queryByText(/Turn off connection alerts/u)).toBeNull();
	});
});
