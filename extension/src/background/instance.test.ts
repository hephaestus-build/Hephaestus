import { once } from "node:events";
import {
	createServer,
	type IncomingHttpHeaders,
	type RequestListener,
	type Server,
} from "node:http";

import { afterEach, describe, expect, it } from "vitest";

import { discoverInstance } from "~/background/instance";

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
	// A public workspace host answers every read with a redirect to the instance (ADR 0155).
	it("refuses an address that redirects, follows nothing and sends no credential", async () => {
		const atInstance: string[] = [];
		const instance = await listen((request, response) => {
			atInstance.push(String(request.url));
			response.end("[]");
		});
		const atWorkspaceHost: IncomingHttpHeaders[] = [];
		const workspaceHost = await listen((request, response) => {
			atWorkspaceHost.push(request.headers);
			response.writeHead(308, { location: `${instance}/w/acme${String(request.url)}` }).end();
		});

		await expect(discoverInstance({ origin: workspaceHost }, true)).rejects.toThrow(
			"No Hephaestus instance answered at that address",
		);

		expect(atInstance).toStrictEqual([]);
		expect(atWorkspaceHost).toHaveLength(1);
		expect(atWorkspaceHost[0]).not.toHaveProperty("cookie");
		expect(atWorkspaceHost[0]).not.toHaveProperty("authorization");
	});
});
