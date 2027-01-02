import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { ExternalDelivery, PersonDataRequest } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { server } from "@/mocks/server";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAt,
	renderRouteAtWithRouter,
} from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/person-data"), ROUTE_RENDER_WAIT.timeout);

const requestId = "11111111-1111-4111-8111-111111111111";
const reply: ExternalDelivery = {
	workspaceId: 7,
	locator: "https://gitlab.example.com/acme/api/-/merge_requests/12#note_345",
	handler: "ADMINISTRATOR",
	addedAfterConfirmation: false,
};

function preview(externalDeliveries: ExternalDelivery[]): Wire<PersonDataRequest> {
	return {
		id: requestId,
		state: "PREVIEW",
		expiresAt: "2099-01-01T00:00:00Z",
		dataFound: true,
		stores: [{ name: "feedback", records: 3, state: "NOT_DONE" }],
		externalDeliveries,
		scope: { accountId: 42, identities: [] },
	};
}

/** Serves the preview and records the body of each erasure request. */
function serve(externalDeliveries: ExternalDelivery[]) {
	const bodies: unknown[] = [];
	let state: PersonDataRequest["state"] = "PREVIEW";
	server.use(
		http.get("*/admin/person-data/providers", () => HttpResponse.json([])),
		http.get("*/admin/person-data/:id", () =>
			HttpResponse.json({ ...preview(externalDeliveries), state }),
		),
		http.post("*/admin/person-data/:id/erase", async ({ request }) => {
			bodies.push(await request.json());
			state = "ERASING";
			return HttpResponse.json({ ...preview(externalDeliveries), state });
		}),
	);
	return bodies;
}

async function erase(choice?: string, action = "Erase data") {
	const user = userEvent.setup();
	await user.click(await screen.findByRole("button", { name: `${action}…` }, ROUTE_RENDER_WAIT));
	const dialog = within(await screen.findByRole("alertdialog"));
	if (choice !== undefined) {
		await user.click(dialog.getByRole("radio", { name: choice }));
	}
	await user.type(dialog.getByLabelText(/to confirm/iu), "ERASE");
	await user.click(dialog.getByRole("button", { name: action }));
}

beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

describe("person data route", () => {
	it("sends that the listed copies are removed", async () => {
		const bodies = serve([reply, { ...reply, workspaceId: 8 }]);
		renderRouteAt(`/admin/person-data?requestId=${requestId}`);
		await erase("I removed all 2 listed copies");
		await expect.poll(() => bodies).toHaveLength(1);
		expect(bodies[0]).toStrictEqual({
			externalCopiesRemoved: true,
			externalCopiesUnconfirmed: false,
		});
	});

	it("sends that a listed copy is not confirmed gone, and never that it was removed", async () => {
		const bodies = serve([reply]);
		renderRouteAt(`/admin/person-data?requestId=${requestId}`);
		await erase("I could not confirm that every copy is gone");
		await expect.poll(() => bodies).toHaveLength(1);
		expect(bodies[0]).toStrictEqual({
			externalCopiesRemoved: false,
			externalCopiesUnconfirmed: true,
		});
	});

	it("sends no resolution when the preview lists no external copies", async () => {
		const bodies = serve([]);
		renderRouteAt(`/admin/person-data?requestId=${requestId}`);
		await erase();
		await expect.poll(() => bodies).toHaveLength(1);
		expect(bodies[0]).toStrictEqual({
			externalCopiesRemoved: false,
			externalCopiesUnconfirmed: false,
		});
		const started = await screen.findByRole("heading", { name: "Erasure in progress" });
		// The button that opened the dialog is gone, so the focus moves to what the page now says.
		await expect.poll(() => document.activeElement).toBe(started);
		expect(screen.queryByRole("button", { name: "Erase data…" })).toBeNull();
	});

	it("keeps the focus on the preview button while the preview opens", async () => {
		serve([]);
		server.use(http.post("*/admin/person-data/preview", () => HttpResponse.json(preview([]))));
		renderRouteAt("/admin/person-data");
		const user = userEvent.setup();
		await user.type(
			await screen.findByLabelText(/account id/iu, undefined, ROUTE_RENDER_WAIT),
			"42",
		);
		const button = screen.getByRole("button", { name: "Preview data" });
		await user.click(button);
		await screen.findByRole("button", { name: "Erase data…" });
		expect(document.activeElement).toBe(button);
	});

	it("says why an erasure was refused, keeps the preview, and drops that when delivery works", async () => {
		serve([]);
		server.use(
			http.post("*/admin/person-data/:id/erase", () =>
				HttpResponse.json(
					{ status: 500, title: "Erasure failed", detail: "Another erasure holds this account." },
					{ status: 500 },
				),
			),
			http.post("*/admin/person-data/:id/delivery", () => HttpResponse.json(preview([]))),
		);
		renderRouteAt(`/admin/person-data?requestId=${requestId}`);
		await erase();
		await screen.findByText(/holds this account/u);
		screen.getByRole("button", { name: "Erase data…" });

		await userEvent.setup().click(screen.getByRole("button", { name: "Deliver to the person" }));
		await expect.poll(() => screen.queryByText(/holds this account/u)).toBeNull();
	});

	it("shows the copy that a refused Resume found", async () => {
		// The server saves the rebuilt selection before it refuses, so the next read lists the copy.
		let found: ExternalDelivery[] = [];
		server.use(
			http.get("*/admin/person-data/providers", () => HttpResponse.json([])),
			http.get("*/admin/person-data/:id", () =>
				HttpResponse.json({
					...preview(found),
					state: "FAILED",
					failureCode: "SELECTION_INCOMPLETE",
				}),
			),
			http.post("*/admin/person-data/:id/erase", () => {
				found = [reply];
				return HttpResponse.json(
					{
						status: 409,
						detail: "Resume found feedback outside Hephaestus that no confirmation covers yet.",
					},
					{ status: 409 },
				);
			}),
		);
		renderRouteAt(`/admin/person-data?requestId=${requestId}`);
		await erase(undefined, "Resume erasure");
		await screen.findByText(reply.locator, undefined, ROUTE_RENDER_WAIT);
		await screen.findByText(/no confirmation covers yet/u);
	});
});

const deliveryPreview = {
	id: "0198f5a2-7c4e-7a10-8f3b-2d6c1e9a4b91",
	state: "PREVIEW",
	expiresAt: "2026-12-02T09:00:00.000Z",
	dataFound: true,
	stores: [{ name: "slack_message", records: 12, state: "NOT_DONE" }],
	externalDeliveries: [],
	scope: { accountId: 42, identities: [] },
} satisfies Wire<PersonDataRequest>;

describe("instance person data delivery", () => {
	beforeEach(() => {
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([])),

			http.get("*/admin/person-data/providers", () => HttpResponse.json([])),
		);
	});

	it("delivers a preview to the person and shows that the admin does not receive it", async () => {
		const delivered = { ...deliveryPreview, deliveredAt: "2026-11-30T09:00:00.000Z" };
		server.use(
			http.get(`*/admin/person-data/${deliveryPreview.id}`, () =>
				HttpResponse.json(deliveryPreview),
			),
			http.post(`*/admin/person-data/${deliveryPreview.id}/delivery`, () => {
				server.use(
					http.get(`*/admin/person-data/${deliveryPreview.id}`, () => HttpResponse.json(delivered)),
				);
				return HttpResponse.json(delivered);
			}),
		);
		renderRouteAtWithRouter(`/admin/person-data?requestId=${deliveryPreview.id}`);

		const deliver = await screen.findByRole(
			"button",
			{ name: "Deliver to the person" },
			ROUTE_RENDER_WAIT,
		);
		const regions = screen.getAllByRole("status");
		fireEvent.click(deliver);

		const deliveredNotice = await screen.findByText("Delivered to the person");
		expect(regions).toContain(deliveredNotice.closest('[role="status"]'));
		expect(screen.getByRole<HTMLButtonElement>("button", { name: "Delivered" }).disabled).toBe(
			true,
		);
	});

	it.each([
		{ status: 409, role: "status" },
		{ status: 500, role: "alert" },
	])("keeps the preview on screen when delivery fails with $status", async ({ status, role }) => {
		server.use(
			http.get(`*/admin/person-data/${deliveryPreview.id}`, () =>
				HttpResponse.json(deliveryPreview),
			),
			http.post(`*/admin/person-data/${deliveryPreview.id}/delivery`, () =>
				HttpResponse.json(
					{
						status,
						title: "Delivery failed",
						detail: "The preview names an identity that the account does not hold.",
					},
					{ status },
				),
			),
		);
		renderRouteAtWithRouter(`/admin/person-data?requestId=${deliveryPreview.id}`);

		const deliver = await screen.findByRole(
			"button",
			{ name: "Deliver to the person" },
			ROUTE_RENDER_WAIT,
		);
		const regions = screen.getAllByRole("status");
		fireEvent.click(deliver);

		const refusal = await screen.findByText(/does not hold/u);
		const announcement = refusal.closest(`[role="${role}"]`);
		expect(announcement).not.toBeNull();
		expect(regions.some((region) => region === announcement)).toBe(role === "status");
		expect(announcement?.parentElement?.closest('[role="status"]')).toBeNull();
		screen.getByRole("button", { name: "Show 1 store" });
	});
});
