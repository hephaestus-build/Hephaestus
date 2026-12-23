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

/**
 * Serves a CLOUD choice whose personal readiness is `readiness`. Records each scope write with its
 * body, and how often the choice and the readiness were read.
 */
function servePersonalAi(readiness: string) {
	const record = { writes: [] as unknown[], choiceReads: 0, readinessReads: 0 };
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/user/features", () => HttpResponse.json(mockFeatureFlags())),
		http.get("*/user/ai-choice", () => {
			record.choiceReads += 1;
			return HttpResponse.json({ choice: "CLOUD", updatedAt: "2026-09-22T10:00:00Z" });
		}),
		http.get("*/user/personal-ai", () => {
			record.readinessReads += 1;
			return HttpResponse.json({ readiness });
		}),
		http.put("*/user/personal-ai/scope", async ({ request }) => {
			record.writes.push({ confirm: await request.json() });
			return HttpResponse.json({ readiness: "READY" });
		}),
		http.delete("*/user/personal-ai/scope", () => {
			record.writes.push("withdraw");
			return HttpResponse.json({ readiness: "CONFIRM_SCOPE" });
		}),
	);
	return record;
}

describe("whether the AI choice covers questions outside a workspace", () => {
	it("extends the choice to the person's own questions, and takes it back", async () => {
		const { writes } = servePersonalAi("CONFIRM_SCOPE");
		renderRouteAtWithRouter("/settings");

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Use it outside a workspace too" },
				ROUTE_RENDER_WAIT,
			),
		);
		fireEvent.click(
			await screen.findByRole("button", { name: "Stop using it outside a workspace" }),
		);

		await screen.findByRole("button", { name: "Use it outside a workspace too" });
		// Confirming names the choice the page shows; withdrawing undoes it.
		expect(writes).toStrictEqual([{ confirm: { aiChoice: "CLOUD" } }, "withdraw"]);
	});

	it("asks for a recent sign-in instead of reporting a failure when confirming needs one", async () => {
		servePersonalAi("CONFIRM_SCOPE");
		server.use(
			http.put("*/user/personal-ai/scope", () =>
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
		renderRouteAtWithRouter("/settings");

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Use it outside a workspace too" },
				ROUTE_RENDER_WAIT,
			),
		);

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText("We could not save this. Try again.")).toBeNull();
	});

	it("confirms nothing and says why when the choice changed since the page showed it", async () => {
		const record = servePersonalAi("CONFIRM_SCOPE");
		server.use(
			http.put("*/user/personal-ai/scope", () =>
				HttpResponse.json(
					{
						status: 409,
						title: "Changed since shown",
						detail: "Your AI choice changed since you saw it. Nothing was recorded.",
						type: "https://docs.hephaestus.build/contributor/api-error-handling#changed-since-shown",
						what: "ai-choice",
					},
					{ status: 409 },
				),
			),
		);
		renderRouteAtWithRouter("/settings");
		const confirm = await screen.findByRole(
			"button",
			{ name: "Use it outside a workspace too" },
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(record.readinessReads).toBe(1));
		const { choiceReads } = record;

		fireEvent.click(confirm);

		await screen.findByText("Your AI choice changed since you saw it. Nothing was recorded.");
		// Still unconfirmed, and both are read again, so the person confirms what they now see.
		screen.getByRole("button", { name: "Use it outside a workspace too" });
		await waitFor(() => {
			expect(record.readinessReads).toBe(2);
			expect(record.choiceReads).toBeGreaterThan(choiceReads);
		});
	});

	it("reads the readiness again when a withdraw is refused, since it may have cleared the scope", async () => {
		const record = servePersonalAi("READY");
		server.use(
			http.delete("*/user/personal-ai/scope", () =>
				HttpResponse.json(
					{ status: 403, title: "Forbidden", detail: "Your account is not active." },
					{ status: 403 },
				),
			),
		);
		renderRouteAtWithRouter("/settings");
		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Stop using it outside a workspace" },
				ROUTE_RENDER_WAIT,
			),
		);

		await screen.findByText("Your account is not active.");
		await waitFor(() => expect(record.readinessReads).toBe(2));
	});

	it("offers nothing to confirm without an AI choice", async () => {
		servePersonalAi("CHOOSE_AI");
		renderRouteAtWithRouter("/settings");
		await screen.findByRole("heading", { name: "Your AI choice" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("radio", { name: NO_AI }, ROUTE_RENDER_WAIT);

		expect(screen.queryByRole("button", { name: /outside a workspace/u })).toBeNull();
	});
});
