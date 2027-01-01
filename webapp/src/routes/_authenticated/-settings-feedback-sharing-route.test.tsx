import { fireEvent, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it } from "vitest";

import { SETTINGS } from "@/domain/navigation/settings-pages";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/settings/privacy", "/settings/general"),
	ROUTE_RENDER_WAIT.timeout,
);

const MENTION = { name: "Mention @ada on public issues" };

it("keeps both choices about public issues locked in another section and back while one is saved", async () => {
	const save = deferred();
	const writes: unknown[] = [];
	let sharing = {
		filesToGitHub: true,
		publicRepository: "acme/hephaestus",
		githubLogin: "ada",
		allowPublic: true,
		mention: false,
	};
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/product-feedback/sharing", () => HttpResponse.json(sharing)),
		http.put("*/product-feedback/sharing", async ({ request }) => {
			writes.push(await request.json());
			await save.promise;
			sharing = { ...sharing, mention: true };
			return HttpResponse.json(sharing);
		}),
	);
	renderRouteAt("/settings/privacy");
	fireEvent.click(await screen.findByRole("switch", MENTION, ROUTE_RENDER_WAIT));

	fireEvent.click(screen.getByRole("link", { name: "General" }));
	await screen.findByRole("region", { name: "General" });
	fireEvent.click(screen.getByRole("link", { name: "Privacy" }));
	const mention = await screen.findByRole("switch", MENTION);
	expect(mention.getAttribute("aria-busy")).toBe("true");
	// Each switch sends both choices, so this one would send the old answer about the mention.
	fireEvent.click(screen.getByRole("switch", { name: SETTINGS["product-feedback"].label }));

	save.resolve();
	await waitFor(() => {
		const saved = screen.getByRole("switch", MENTION);
		expect(saved.getAttribute("aria-checked")).toBe("true");
		expect(saved.getAttribute("aria-busy")).toBe("false");
	});
	expect(writes).toStrictEqual([{ allowPublic: true, mention: true }]);
});
