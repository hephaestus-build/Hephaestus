import { beforeAll, describe, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { catalogReads, learningReads } from "@/modules/learning/entry/learning-server-fixture";
import { consequentialButtonsOn } from "@/test/confirm-sweep";
import {
	accountHandlers,
	instanceHandlers,
	workspaceHandlers,
} from "@/test/confirm-sweep-fixtures";
import { openablePageRoutes } from "@/test/confirm-sweep-routes";
import { loadRouteCode, ROUTE_RENDER_WAIT } from "@/test/router-harness";

/** Buttons that a page must show, so that a sweep which finds no button does not pass. */
const EXPECTED_BUTTONS = new Map([["Mentoring: Programs: Manage (programs)", ["Create program"]]]);

const PAGES = openablePageRoutes().map((page) => ({
	...page,
	expected: EXPECTED_BUTTONS.get(page.name) ?? [],
}));

describe("the pages that open_page opens", () => {
	beforeAll(async () => {
		await loadRouteCode(...PAGES.map(({ url }) => url));
	}, ROUTE_RENDER_WAIT.timeout);

	it("include the pages with the expected buttons", () => {
		expect(PAGES.map(({ name }) => name)).toStrictEqual(
			expect.arrayContaining([...EXPECTED_BUTTONS.keys()]),
		);
	});

	it.for(PAGES)(
		"$name marks each submit and destructive button that page tools reach",
		async (page, { signal }) => {
			server.use(
				...learningReads,
				...catalogReads,
				...accountHandlers,
				...instanceHandlers,
				...workspaceHandlers(),
			);
			const { checked, unmarked } = await consequentialButtonsOn(page, signal);
			expect(
				unmarked,
				"A button whose press writes takes data-agent-confirm with one sentence that says what it does (ADR 0170 decision 3).",
			).toStrictEqual([]);
			expect(checked).toStrictEqual(expect.arrayContaining(page.expected));
		},
	);
});
