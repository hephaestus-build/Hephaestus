import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { ReviewContext } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { SWEEP_TIMEOUT, sweepControlsOn } from "@/test/confirm-sweep";
import {
	accountHandlers,
	instanceHandlers,
	workspaceHandlers,
} from "@/test/confirm-sweep-fixtures";
import { type OpenablePage, openablePageRoutes } from "@/test/confirm-sweep-routes";
import { loadRouteCode, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const PAGES = openablePageRoutes();

/** The openable page of a command id; a missing id is a broken fixture, not a pass. */
function pageOf(id: string): OpenablePage {
	const page = PAGES.find(({ name }) => name.endsWith(`(${id})`));
	if (page === undefined) {
		throw new Error(`open_page lists no page for the command "${id}".`);
	}
	return page;
}

async function sweep(page: OpenablePage, signal: AbortSignal) {
	server.use(
		...accountHandlers,
		...instanceHandlers,
		...workspaceHandlers(),
		// A press on a work item reads whether a review can be asked for.
		http.get("*/workspaces/:workspaceSlug/practices/review-context", () =>
			HttpResponse.json({
				requestAllowed: false,
				canInspectReviewDetails: false,
				workspaceId: "1",
				workspaceSlug: "acme",
			} satisfies Wire<ReviewContext>),
		),
		// A press that writes needs no answer from a fixture: the sweep counts the request, not its result.
		http.post("*", () => HttpResponse.json({})),
		http.put("*", () => HttpResponse.json({})),
		http.patch("*", () => HttpResponse.json({})),
		http.delete("*", () => HttpResponse.json({})),
	);
	return sweepControlsOn(page, signal);
}

describe("the confirm sweep over the pages that open_page opens", () => {
	beforeAll(async () => {
		await loadRouteCode(...PAGES.map(({ url }) => url));
	}, ROUTE_RENDER_WAIT.timeout);

	it.for(PAGES)(
		"$name marks each submit and destructive control that page tools reach",
		{ timeout: SWEEP_TIMEOUT },
		async (page, { signal }) => {
			const { unmarked } = await sweep(page, signal);
			expect(
				unmarked,
				"A control whose press writes takes data-agent-confirm with one sentence that says what it does (ADR 0170 decision 3).",
			).toStrictEqual([]);
		},
	);

	it(
		"reaches the controls it checks, so an empty result is not a pass by default",
		async ({ signal }) => {
			const settings = await sweep(pageOf("user-settings"), signal);
			expect(settings.checked).toStrictEqual(
				expect.arrayContaining([
					expect.stringMatching(/: "Leave Acme"$/u),
					// Found by the press, not by its kind: a plain button that sends a request.
					expect.stringMatching(/: "Request export"$/u),
				]),
			);
			const form = await sweep(pageOf("create-practice"), signal);
			expect(form.checked).toStrictEqual(
				expect.arrayContaining([expect.stringMatching(/: "Create practice"$/u)]),
			);
		},
		SWEEP_TIMEOUT,
	);
});
