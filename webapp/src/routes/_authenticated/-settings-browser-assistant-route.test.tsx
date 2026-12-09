import { fireEvent, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, describe, expect, it } from "vitest";

import type { AiChoice } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { nextFrame } from "@/test/async";
import { installModelContext } from "@/test/model-context";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings"), ROUTE_RENDER_WAIT.timeout);

afterEach(() => {
	delete document.modelContext;
	window.localStorage.clear();
});

const SWITCH = "Let this browser’s assistant use Hephaestus pages";
/** `currentUser` in the mock fixtures has the id 42. */
const GRANT_KEY = "hephaestus:browser-assistant:42";

const answered = { features: false, aiChoice: false };

function serve({ pageTools, choice }: { pageTools: boolean; choice: AiChoice | null }) {
	answered.features = false;
	answered.aiChoice = false;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/user/features", () => {
			answered.features = true;
			return HttpResponse.json(mockFeatureFlags({ PAGE_TOOLS: pageTools }));
		}),
		http.get("*/user/ai-choice", () => {
			answered.aiChoice = true;
			return HttpResponse.json({ choice, updatedAt: null });
		}),
	);
}

/** Both answers that the setting depends on are in, and the page rendered them. */
async function settingsLoaded() {
	renderRouteAt("/settings");
	await screen.findByRole("button", { name: "Save AI choice" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(answered).toStrictEqual({ features: true, aiChoice: true }));
	await nextFrame();
}

describe("the Browser assistant setting", () => {
	it.each(["CLOUD", "IN_HOUSE_ONLY"] as const)(
		"shows under %s, turns the grant on in this browser, and off again",
		async (choice) => {
			serve({ pageTools: true, choice });
			installModelContext();
			await settingsLoaded();

			const control = await screen.findByRole("switch", { name: SWITCH }, ROUTE_RENDER_WAIT);
			expect(control.getAttribute("aria-checked")).toBe("false");
			fireEvent.click(control);
			await waitFor(() => expect(window.localStorage.getItem(GRANT_KEY)).toBe("granted"));
			expect(control.getAttribute("aria-checked")).toBe("true");

			fireEvent.click(control);
			await waitFor(() => expect(window.localStorage.getItem(GRANT_KEY)).toBeNull());
		},
	);

	it.each([
		["under No AI", { pageTools: true, choice: "NO_AI" }],
		["before an AI choice", { pageTools: true, choice: null }],
		["while the feature is off", { pageTools: false, choice: "CLOUD" }],
	] as const)("is not shown %s", async (_case, answers) => {
		serve(answers);
		installModelContext();
		await settingsLoaded();

		expect(screen.queryByRole("heading", { name: "Browser assistant" })).toBeNull();
		expect(screen.queryByRole("switch", { name: SWITCH })).toBeNull();
	});

	it("is not shown in a browser without WebMCP", async () => {
		serve({ pageTools: true, choice: "CLOUD" });
		await settingsLoaded();

		expect(screen.queryByRole("heading", { name: "Browser assistant" })).toBeNull();
		expect(screen.queryByRole("switch", { name: SWITCH })).toBeNull();
	});
});
