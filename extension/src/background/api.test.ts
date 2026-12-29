import { once } from "node:events";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import { fakeBrowser } from "@webext-core/fake-browser";

import { afterEach, describe, expect, it, vi } from "vitest";

import type {
	DeliveredWorkFeedback,
	ItemRef,
	ReviewRequestOutcome,
	WorkAcrossWorkspaces,
} from "~/api/types.gen";
import { AuthenticatedApi, publicApi } from "~/background/api";
import {
	type Credentials,
	type Issuer,
	type SessionRecord,
	SessionStore,
} from "~/background/session";
import { workspaceSites } from "~/background/site-access";
import { required } from "~/testing/required";

vi.mock("@wxt-dev/browser", () => ({ browser: fakeBrowser }));

const NOW = Date.parse("2026-09-26T12:00:00Z");
const A: Issuer = {
	origin: "https://a.example.test",
	apiBase: "https://a.example.test/api",
	webAppOrigin: "https://a.example.test",
};
const B: Issuer = {
	origin: "https://b.example.test",
	apiBase: "https://b.example.test/api",
	webAppOrigin: "https://b.example.test",
};

function family(issuer: Issuer, suffix: string, accessExpiresInMs = 60 * 60_000): Credentials {
	return {
		issuer,
		tokens: {
			accessToken: `access-${suffix}`,
			accessTokenExpiresAt: new Date(NOW + accessExpiresInMs).toISOString(),
			refreshToken: `refresh-${suffix}`,
			sessionExpiresAt: new Date(NOW + 7 * 24 * 60 * 60_000).toISOString(),
		},
	};
}

interface Sent {
	host: string;
	path: string;
	redirect: RequestRedirect;
	/** The authorisation header and the body: where a credential would travel. */
	carries: string;
}

/** A store wired to the real client, as the worker wires it. */
function worker(initial: SessionRecord) {
	let record = initial;
	const store = new SessionStore({
		storage: {
			read: async () => structuredClone(record),
			write: async (next) => {
				record = structuredClone(next);
			},
		},
		refresh: async (issuer, refreshToken) => publicApi.refresh(issuer.apiBase, refreshToken),
		revoke: async (issuer, refreshToken) => publicApi.revoke(issuer.apiBase, refreshToken),
		now: () => NOW,
		onChange: () => undefined,
	});
	return { store, current: () => record };
}

function json(body: unknown, status = 200): Response {
	return Response.json(body, { status });
}

function itemRef(id: string): ItemRef {
	return {
		id,
		kind: "scm.pull_request",
		provider: "GITHUB",
		label: `#${id}`,
		title: "Add login",
		url: `https://github.com/octo/app/pull/${id}`,
		container: "octo/app",
	};
}

function recordFetch(respond: (request: Request) => Promise<Response>) {
	const sent: Sent[] = [];
	vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
		const request = new Request(input, init);
		const url = new URL(request.url);
		const body = request.method === "GET" ? "" : await request.clone().text();
		sent.push({
			host: url.host,
			path: url.pathname,
			redirect: request.redirect,
			carries: `${request.headers.get("Authorization") ?? ""} ${body}`,
		});
		return respond(request);
	});
	return sent;
}

/** An instance whose refresh answers when the test says, whose logout succeeds, and nothing else. */
function refreshHeldBy(refresh: Promise<Response>) {
	return async (request: Request): Promise<Response> => {
		const { pathname } = new URL(request.url);
		if (pathname.endsWith("/auth/client/refresh")) {
			return refresh;
		}
		if (pathname.endsWith("/auth/client/logout")) {
			return new Response(null, { status: 204 });
		}
		return json([]);
	};
}

/** A real server that redirects a refresh elsewhere, recording every path it was asked for. */
function redirectingRefresh(received: string[]) {
	return (request: IncomingMessage, response: ServerResponse) => {
		// Another local process can probe a newly opened port. Only the refresh call counts.
		if (request.method !== "POST") {
			response.writeHead(404).end();
			return;
		}
		received.push(request.url ?? "");
		if (request.url === "/api/auth/client/refresh") {
			response.writeHead(307, { Location: "/elsewhere" });
			response.end();
			return;
		}
		response.writeHead(200, { "Content-Type": "application/json" });
		response.end("{}");
	};
}

function portOf(address: ReturnType<Server["address"]>): number {
	return typeof address === "object" && address !== null ? address.port : 0;
}

afterEach(() => {
	vi.unstubAllGlobals();
});

describe("credential lineage across an instance change", () => {
	it("sends every credential of A's family to A only, even when A's refresh lands after B", async () => {
		const { store, current } = worker({ generation: 1, epoch: 1, credentials: family(A, "a", 0) });
		const refreshReply = Promise.withResolvers<Response>();
		const sent = recordFetch(refreshHeldBy(refreshReply.promise));
		const api = AuthenticatedApi.fromSnapshot(await store.snapshot(), store);
		const pending = api?.workspaces();
		await vi.waitFor(() => {
			expect(sent.map((request) => request.path)).toContain("/api/auth/client/refresh");
		});
		// The user switches to B and signs in there while A's refresh is out.
		await store.signOut();
		await store.adopt(family(B, "b"), current().epoch);
		refreshReply.resolve(json(family(A, "a2").tokens));
		await expect(pending).rejects.toMatchObject({ code: "signed-out" });

		const carryingA = sent.filter((request) => /(?:access|refresh)-a2?\b/u.test(request.carries));
		expect(carryingA.map((request) => [request.host, request.path])).toStrictEqual([
			["a.example.test", "/api/auth/client/refresh"],
			["a.example.test", "/api/auth/client/logout"],
			["a.example.test", "/api/auth/client/logout"],
		]);
		// B's family was never sent anywhere by work that began under A, and is still stored.
		expect(sent.some((request) => request.carries.includes("-b"))).toBe(false);
		expect(current().credentials).toStrictEqual(family(B, "b"));
	});

	it("never pairs an API built for A with B's token", async () => {
		const { store, current } = worker({ generation: 1, epoch: 1, credentials: family(A, "a") });
		const sent = recordFetch(async () => json([]));
		// The instance and the credentials were read together — for A…
		const api = AuthenticatedApi.fromSnapshot(await store.snapshot(), store);
		// …and before the call goes out the store has moved to B.
		await store.signOut();
		await store.adopt(family(B, "b"), current().epoch);
		const revokesOfA = sent.length;
		await expect(api?.workspaces()).rejects.toMatchObject({ code: "stale" });
		expect(sent.slice(revokesOfA)).toStrictEqual([]);
	});

	it("reads a workspace without a Git login and requests site access only for the connected workspace", async () => {
		const { store } = worker({ generation: 1, epoch: 1, credentials: family(A, "a") });
		const course = { workspaceSlug: "course", displayName: "Course", status: "ACTIVE" };
		const team = {
			workspaceSlug: "team",
			displayName: "Team",
			status: "ACTIVE",
			providerType: "GITHUB",
			accountLogin: "team",
		};
		const responses = new Map<string, unknown>([
			["/api/workspaces", [course, team]],
			["/api/workspaces/course", course],
			["/api/workspaces/team", team],
		]);
		const sent = recordFetch(async (request) =>
			json(required(responses.get(new URL(request.url).pathname))),
		);
		const api = required(AuthenticatedApi.fromSnapshot(await store.snapshot(), store));
		await expect(api.workspace("course")).resolves.toMatchObject(course);
		await expect(workspaceSites(api)).resolves.toStrictEqual([
			{
				slug: "team",
				displayName: "Team",
				providerType: "GITHUB",
				siteOrigin: "https://github.com",
			},
		]);
		expect(sent.map((request) => request.path)).toStrictEqual([
			"/api/workspaces/course",
			"/api/workspaces",
			"/api/workspaces/team",
		]);
	});

	it("goes to the issuer of the stored family, not to a newer configuration", async () => {
		const { store } = worker({ generation: 1, epoch: 1, credentials: family(A, "a") });
		const sent = recordFetch(async () => json([]));
		const api = AuthenticatedApi.fromSnapshot(await store.snapshot(), store);
		await api?.workspaces();
		expect(sent.map((request) => [request.host, request.carries.trim()])).toStrictEqual([
			["a.example.test", "Bearer access-a"],
		]);
	});
});

describe("redirects", () => {
	it("marks every API request as not following redirects", async () => {
		const sent = recordFetch(async () => json({ registered: true }));
		await publicApi.isRegistered(A.apiBase, "id");
		expect(sent.map((request) => request.redirect)).toStrictEqual(["error"]);
	});

	it("does not re-send a refresh secret to where a 307 points", async () => {
		const received: string[] = [];
		const server = createServer(redirectingRefresh(received));
		server.listen(0, "127.0.0.1");
		await once(server, "listening");
		const port = portOf(server.address());
		try {
			await expect(
				publicApi.refresh(`http://127.0.0.1:${port}/api`, "refresh-secret"),
			).resolves.toStrictEqual({ status: "unavailable" });
			expect(received).toStrictEqual(["/api/auth/client/refresh"]);
		} finally {
			server.close();
		}
	});
});

async function reportApi(respond: (request: Request) => Promise<Response>) {
	const { store } = worker({ generation: 1, epoch: 1, credentials: family(A, "a") });
	const requests: Request[] = [];
	recordFetch(async (request) => {
		requests.push(request);
		return respond(request);
	});
	const built = AuthenticatedApi.fromSnapshot(await store.snapshot(), store);
	if (built === undefined) {
		throw new Error("No session");
	}
	return { built, requests };
}

describe("the report's calls", () => {
	it("asks for the reader's own results on one exact item, most actionable first", async () => {
		const { built, requests } = await reportApi(async () =>
			json({ content: [], totalElements: 0 }),
		);
		await built.ownResults("team", "16", 25);
		const url = new URL(required(requests[0], "the request").url);
		expect(url.pathname).toBe("/api/workspaces/team/practices/results");
		expect(Object.fromEntries(url.searchParams)).toStrictEqual({
			itemId: "16",
			displayableOnly: "true",
			sort: "ACTIONABILITY",
			size: "25",
		});
	});

	it("posts one review request, and returns a refusal as the server's answer", async () => {
		const refusal: ReviewRequestOutcome = {
			status: "REFUSED",
			reason: "COOLDOWN_ACTIVE",
		};
		const { built, requests } = await reportApi(async () => json(refusal));
		await expect(built.requestReview("team", "16")).resolves.toStrictEqual(refusal);
		expect(requests).toHaveLength(1);
		const [request] = requests;
		expect(request?.method).toBe("POST");
		expect(new URL(required(request, "the request").url).pathname).toBe(
			"/api/workspaces/team/practices/review-requests",
		);
		await expect(request?.json()).resolves.toStrictEqual({ itemId: "16" });
	});

	it("says a forbidden request as such, not as a server failure", async () => {
		for (const status of [403, 404]) {
			const forbidden = await reportApi(async () => json({ title: "Forbidden" }, status));
			await expect(forbidden.built.requestReview("team", "1")).rejects.toMatchObject({
				code: "forbidden",
			});
		}
	});

	it("asks for the reader's own comments on the work by its address, with the session's bearer", async () => {
		const answer: DeliveredWorkFeedback = {
			item: itemRef("16"),
			feedback: [
				{
					id: "5c1f7a90-1b2c-4d3e-8f90-a1b2c3d4e5f6",
					deliveredAt: "2026-09-26T11:00:00Z",
					practices: [{ slug: "clear-work", name: "Clear work" }],
					copies: [
						{
							id: "6d2a8b01-2c3d-4e5f-9a01-b2c3d4e5f607",
							kind: "SUMMARY",
							externalRef: "IC_kwDOA",
							externalUrl: "https://github.com/octo/app/pull/16#issuecomment-1",
							postedAt: "2026-09-26T11:00:00Z",
						},
					],
				},
			],
		};
		const { built, requests } = await reportApi(async () => json(answer));
		const work = "https://github.com/octo/app/pull/16";
		await expect(built.workFeedback("team", work)).resolves.toStrictEqual(answer);
		expect(requests).toHaveLength(1);
		const [request] = requests;
		const url = new URL(required(request, "the request").url);
		expect(request?.method).toBe("GET");
		expect(url.origin).toBe(A.origin);
		expect(url.pathname).toBe("/api/workspaces/team/practices/feedback/on-work");
		expect(Object.fromEntries(url.searchParams)).toStrictEqual({ url: work });
		expect(request?.headers.get("Authorization")).toBe("Bearer access-a");
		expect(request?.credentials).toBe("omit");
	});

	it("fails a refused read of the reader's comments rather than answering with none", async () => {
		for (const status of [403, 404]) {
			const { built } = await reportApi(async () => json({ title: "Refused" }, status));
			await expect(
				built.workFeedback("team", "https://github.com/octo/app/pull/16"),
			).rejects.toMatchObject({
				code: "server",
				message:
					"Hephaestus did not accept the request. Try again. If it keeps failing, contact your instance operator.",
			});
		}
	});

	it("asks once for the work by its address, with the session's bearer", async () => {
		const answer: WorkAcrossWorkspaces = { workspaces: [], unavailable: [] };
		const { built, requests } = await reportApi(async () => json(answer));
		const work = "https://github.com/octo/app/pull/16";
		await expect(built.work(work)).resolves.toStrictEqual(answer);
		expect(requests).toHaveLength(1);
		const [request] = requests;
		const url = new URL(required(request, "the request").url);
		expect(request?.method).toBe("GET");
		expect(url.pathname).toBe("/api/user/work");
		expect(Object.fromEntries(url.searchParams)).toStrictEqual({ url: work });
		expect(request?.headers.get("Authorization")).toBe("Bearer access-a");
		expect(request?.credentials).toBe("omit");
	});

	it("tells a server without that read apart from one that refuses it", async () => {
		const work = "https://github.com/octo/app/pull/16";
		const older = await reportApi(async () => json({ title: "Not found" }, 404));
		await expect(older.built.work(work)).resolves.toBeUndefined();
		const refusing = await reportApi(async () => json({ title: "Forbidden" }, 403));
		await expect(refusing.built.work(work)).rejects.toMatchObject({ code: "server" });
	});

	it("reports a refused section check as a failure, not as work that is not there", async () => {
		const missing = await reportApi(async () => json({ title: "Not found" }, 404));
		await expect(
			missing.built.resolve("team", "https://github.com/octo/app/pull/16"),
		).resolves.toBeUndefined();
		const refusing = await reportApi(async () => json({ title: "Forbidden" }, 403));
		await expect(
			refusing.built.resolve("team", "https://github.com/octo/app/pull/16"),
		).rejects.toMatchObject({ code: "server" });
	});

	it("never reads the in-app feedback endpoint, which records delivery", async () => {
		const { built, requests } = await reportApi(async () =>
			json({ content: [], totalElements: 0 }),
		);
		await built.ownResults("team", "16", 25);
		await built.workFeedback("team", "https://github.com/octo/app/pull/16").catch(() => undefined);
		expect(requests.some((request) => request.url.includes("/feedback/in-app"))).toBe(false);
	});
});
