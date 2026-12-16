import { screen, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { expectPendingRetry, holdReadRetry } from "@/test/read-retry";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/privacy"), ROUTE_RENDER_WAIT.timeout);

it("keeps the header Reconnect focused while the session loads again", async () => {
	server.use(http.get("*/legal-overrides/privacy.md", () => HttpResponse.text("Privacy notice.")));
	const read = holdReadRetry("*/user", () => HttpResponse.json({ status: 401 }, { status: 401 }));
	renderRouteAt("/privacy");
	const header = await screen.findByRole("banner", {}, ROUTE_RENDER_WAIT);
	const retry = await within(header).findByRole("button", { name: "Reconnect" });
	try {
		await expectPendingRetry(retry, read.readCount, undefined, undefined, "Reconnecting…");
	} finally {
		read.finish();
	}
	await within(header).findByRole("button", { name: "Sign in" });
	expect(retry.isConnected).toBe(false);
});
