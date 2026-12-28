import { fireEvent, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import { AI_CHOICE_WORDING_VERSION } from "@/components/practice-vocabulary/data-handling-defs";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings"), ROUTE_RENDER_WAIT.timeout);

const NO_AI = /^No AI /u;

describe("the account AI choice on the settings page", () => {
	it("saves the answer and shows it as the saved one", async () => {
		const bodies: unknown[] = [];
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([])),
			http.get("*/user/features", () => HttpResponse.json(mockFeatureFlags())),
			http.put("*/user/ai-choice", async ({ request }) => {
				bodies.push(await request.json());
				return HttpResponse.json({ choice: "NO_AI", updatedAt: "2026-09-22T10:00:00Z" });
			}),
		);
		renderRouteAtWithRouter("/settings");
		await screen.findByRole("heading", { name: "Your AI choice" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("radio", { name: NO_AI }, ROUTE_RENDER_WAIT);

		fireEvent.click(screen.getByRole("radio", { name: NO_AI }));
		expect(bodies).toStrictEqual([]);
		fireEvent.click(screen.getByRole("button", { name: "Save AI choice" }));

		await waitFor(() =>
			expect(bodies).toStrictEqual([
				{ choice: "NO_AI", wordingVersion: AI_CHOICE_WORDING_VERSION },
			]),
		);
		await waitFor(() => {
			expect(screen.getByRole("radio", { name: NO_AI }).getAttribute("aria-checked")).toBe("true");
			// Saved: nothing is left to submit until the answer changes again.
			expect(
				screen.getByRole<HTMLButtonElement>("button", { name: "Save AI choice" }).disabled,
			).toBe(true);
		});
	});

	it("shows the answer as saved while only its recovery record waits", async () => {
		let saved = "CLOUD";
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([])),
			http.get("*/user/features", () => HttpResponse.json(mockFeatureFlags())),
			http.get("*/user/ai-choice", () =>
				HttpResponse.json({ choice: saved, updatedAt: "2026-09-22T10:00:00Z" }),
			),
			http.put("*/user/ai-choice", () => {
				saved = "NO_AI";
				return HttpResponse.json(
					{ status: 503, title: "Pending", type: problemType("journal-pending") },
					{ status: 503 },
				);
			}),
		);
		renderRouteAtWithRouter("/settings");
		fireEvent.click(await screen.findByRole("radio", { name: NO_AI }, ROUTE_RENDER_WAIT));
		fireEvent.click(screen.getByRole("button", { name: "Save AI choice" }));

		// Once the page knows the saved answer, the earlier one is a change that the person can save.
		await waitFor(() => {
			fireEvent.click(screen.getByRole("radio", { name: /^Cloud /u }));
			expect(
				screen.getByRole<HTMLButtonElement>("button", { name: "Save AI choice" }).disabled,
			).toBe(false);
		});
		expect(screen.queryByText("We could not save your AI choice. Try again.")).toBeNull();
	});
});
