import { HttpResponse, http } from "msw";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import { createClient } from "@/api/client";
import { problemKeepsLastRead } from "@/lib/problem-detail";
import { server } from "@/mocks/server";

import { nameResponseStatus } from "./response-status";

const client = createClient({ baseUrl: location.origin });
let remove: () => void;
beforeEach(() => {
	remove = nameResponseStatus(client);
});
afterEach(() => remove());

async function failureOf(answer: () => Response): Promise<unknown> {
	server.use(http.get("*/thing", answer));
	try {
		await client.get({ url: "/thing", throwOnError: true });
	} catch (error) {
		return error;
	}
	throw new Error("The request succeeded.");
}

describe("a failed request", () => {
	it.each([
		["a proxy's page", () => HttpResponse.html("<h1>Forbidden</h1>", { status: 403 })],
		["an empty body", () => new HttpResponse(null, { status: 403 })],
		["a body without a status", () => HttpResponse.json({ error: "no" }, { status: 403 })],
	])("is a refusal and no lost connection when 403 comes with %s", async (_body, answer) => {
		const failure = await failureOf(answer);
		expect(failure).toMatchObject({ status: 403 });
		expect(problemKeepsLastRead(failure)).toBe(false);
	});

	it("keeps the server's own problem, and has no status when no answer came", async () => {
		const problem = { status: 404, detail: "Gone" };
		await expect(
			failureOf(() => HttpResponse.json(problem, { status: 404 })),
		).resolves.toStrictEqual(problem);
		const lost = await failureOf(() => HttpResponse.error());
		expect(problemKeepsLastRead(lost)).toBe(true);
	});
});
