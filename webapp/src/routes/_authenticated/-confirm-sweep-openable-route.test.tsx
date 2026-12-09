import { beforeAll, describe, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { unmarkedControlsOn } from "@/test/confirm-sweep";
import {
	accountHandlers,
	instanceHandlers,
	workspaceHandlers,
} from "@/test/confirm-sweep-fixtures";
import { openablePageRoutes } from "@/test/confirm-sweep-routes";
import { loadRouteCode, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const PAGES = openablePageRoutes();

describe("the confirm sweep over the pages that open_page opens", () => {
	beforeAll(async () => {
		await loadRouteCode(...PAGES.map(({ url }) => url));
	}, ROUTE_RENDER_WAIT.timeout);

	it.each(PAGES)(
		"$name marks each submit and destructive control that page tools reach",
		async (page) => {
			server.use(...accountHandlers, ...instanceHandlers, ...workspaceHandlers());
			await expect(
				unmarkedControlsOn(page),
				"A control that writes or sends on a press takes data-agent-confirm with one sentence that says what it does, on the control itself (ADR 0170 decision 3).",
			).resolves.toStrictEqual([]);
		},
		60_000,
	);
});
