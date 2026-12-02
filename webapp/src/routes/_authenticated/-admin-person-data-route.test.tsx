import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { ExternalDelivery, PersonDataRequest } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { server } from "@/mocks/server";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/person-data"), ROUTE_RENDER_WAIT.timeout);

const requestId = "11111111-1111-4111-8111-111111111111";
const reply: ExternalDelivery = {
	workspaceId: 7,
	locator: "https://gitlab.example.com/acme/api/-/merge_requests/12#note_345",
	handler: "ADMINISTRATOR",
};

function preview(externalDeliveries: ExternalDelivery[]): Wire<PersonDataRequest> {
	return {
		id: requestId,
		state: "PREVIEW",
		expiresAt: "2099-01-01T00:00:00Z",
		counts: { feedback: 2 },
		completed: {},
		externalDeliveries,
		scope: { accountId: 42, identities: [] },
	};
}

/** Serves the preview and records the body of each erasure request. */
function serve(externalDeliveries: ExternalDelivery[]) {
	const bodies: unknown[] = [];
	server.use(
		http.get("*/admin/person-data/providers", () => HttpResponse.json([])),
		http.get("*/admin/person-data/:id", () => HttpResponse.json(preview(externalDeliveries))),
		http.post("*/admin/person-data/:id/erase", async ({ request }) => {
			bodies.push(await request.json());
			return HttpResponse.json({ ...preview(externalDeliveries), state: "ERASING" });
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
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/admin/settings", () =>
			HttpResponse.json({ silentModeEngaged: false, etag: '"0"' }),
		),
	);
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
						detail: "Resume found feedback outside Hephaestus that this request did not list.",
					},
					{ status: 409 },
				);
			}),
		);
		renderRouteAt(`/admin/person-data?requestId=${requestId}`);
		await erase(undefined, "Resume erasure");
		await screen.findByText(reply.locator, undefined, ROUTE_RENDER_WAIT);
	});
});
