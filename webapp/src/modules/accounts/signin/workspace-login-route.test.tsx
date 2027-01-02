import { screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";

import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/w/acme/login"), ROUTE_RENDER_WAIT.timeout);

const requested: string[] = [];
const record = ({ request }: { request: Request }) => {
	requested.push(new URL(request.url).pathname);
};

beforeEach(() => {
	requested.length = 0;
	server.use(
		unauthenticatedUser,
		http.get("*/identity-providers", () =>
			HttpResponse.json([
				{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB", use: "SIGN_IN" },
			]),
		),
	);
	server.events.on("request:start", record);
});

afterEach(() => {
	server.events.removeListener("request:start", record);
});

describe("a workspace's sign-in page", () => {
	it("names no workspace and reads none for a visitor who is not signed in", async () => {
		renderRouteAtWithRouter("/w/acme/login");

		await screen.findByRole("heading", { name: "Sign in to your workspace" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("button", { name: "Continue with GitHub" });
		expect(requested.filter((path) => path.includes("/workspaces/acme"))).toStrictEqual([]);
	});
});
