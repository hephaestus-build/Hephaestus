import { once } from "node:events";
import { createServer, type RequestListener, type Server } from "node:http";
import { fakeBrowser } from "@webext-core/fake-browser";

import { afterEach, describe, expect, it, vi } from "vitest";

import { discoverInstance } from "~/background/instance";

vi.mock("@wxt-dev/browser", () => ({ browser: fakeBrowser }));

const servers: Server[] = [];

async function listen(listener: RequestListener): Promise<string> {
	const server = createServer(listener);
	servers.push(server);
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	if (address === null || typeof address === "string") {
		throw new TypeError("The server has no port");
	}
	return `http://127.0.0.1:${String(address.port)}`;
}

afterEach(() => {
	for (const server of servers.splice(0)) {
		server.closeAllConnections();
		server.close();
	}
});

describe("discoverInstance", () => {
	// The calls omit credentials, which `api.test.ts` asserts; Node's fetch has no cookie store to prove it here.
	it("refuses an address that redirects and follows nothing", async () => {
		const atInstance: string[] = [];
		const instance = await listen((request, response) => {
			atInstance.push(String(request.url));
			response.end("[]");
		});
		const atRedirect: string[] = [];
		const redirecting = await listen((request, response) => {
			atRedirect.push(String(request.url));
			response.writeHead(308, { location: `${instance}/w/acme${String(request.url)}` }).end();
		});

		await expect(discoverInstance({ origin: redirecting }, true)).rejects.toThrow(
			"No Hephaestus instance answered at that address",
		);

		expect(atInstance).toStrictEqual([]);
		expect(atRedirect).toStrictEqual(["/.well-known/hephaestus.json", "/api/identity-providers"]);
	});
});
