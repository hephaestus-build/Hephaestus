import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import { listPlacesQueryKey, listToolsQueryKey } from "@/api/@tanstack/react-query.gen";
import type { CursorPageDtoPerson } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { testReadRetry } from "@/test/read-retry";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { preloadPeople, peopleRead } from "./-people-read";

beforeAll(
	async () => loadRouteCode("/w/acme/people", "/w/globex/people"),
	ROUTE_RENDER_WAIT.timeout,
);

const FAILED = "Couldn’t load people";
const NONE = /No people/u;

function directory(name: string): CursorPageDtoPerson {
	return {
		content: [
			{
				key: "account:17:7",
				name,
				accounts: [
					{
						key: "17:7",
						automated: false,
						places: [],
						reference: exampleReference({
							provider: "GITHUB",
							kind: "USER",
							id: "7",
							title: "Tool account",
							nativeLabel: "actor",
						}),
					},
				],
			},
		],
	};
}
/** A member of two workspaces, so the page can move from one to the other. */
function member() {
	server.use(
		http.get("*/workspaces/:workspaceSlug/places", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/tools", () => HttpResponse.json([])),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme"), workspaceListItem("globex", { id: 2 })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
	);
	vi.stubGlobal("IntersectionObserver", ObserverStub);
}

testReadRetry({
	path: "/w/acme/people",
	endpoint: "*/workspaces/acme/people",
	heading: "People",
	loaded: { role: "link", name: /^Jane Doe/u },
	refusalTitle: "You do not have access to people",
	prepare: member,
	success: () => HttpResponse.json(directory("Jane Doe")),
});

const REFRESH_FAILED = "Couldn’t refresh people";

/** Acme's people, read once, then read again through their generated key with `answer`. */
async function refreshWith(answer: () => Response) {
	member();
	let refreshing = false;
	server.use(
		http.get("*/workspaces/:workspaceSlug/people", () =>
			refreshing ? answer() : HttpResponse.json(directory("Jane Doe")),
		),
	);
	const { queryClient } = renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
	refreshing = true;
	await act(async () =>
		queryClient.invalidateQueries({
			queryKey: peopleRead("acme").queryKey,
			exact: true,
		}),
	);
	return {
		succeed: () => {
			refreshing = false;
		},
	};
}

describe("a refresh of the people page", () => {
	it("keeps the people on screen when it fails, until a retry reads them", async () => {
		const user = userEvent.setup();
		const { succeed } = await refreshWith(() => new HttpResponse(null, { status: 503 }));

		await screen.findByText(REFRESH_FAILED);
		screen.getByRole("link", { name: /^Jane Doe/u });

		succeed();
		const retryResponse = deferred<Response>();
		server.use(http.get("*/workspaces/acme/people", async () => retryResponse.promise));
		await user.click(screen.getByRole("button", { name: "Retry" }));
		const retrying = await screen.findByRole("button", { name: "Retrying…" });
		expect(retrying.getAttribute("aria-disabled")).toBe("true");
		screen.getByRole("link", { name: /^Jane Doe/u });

		retryResponse.resolve(HttpResponse.json(directory("Jane Doe")));
		await waitFor(() => expect(screen.queryByText(REFRESH_FAILED)).toBeNull());
		screen.getByRole("link", { name: /^Jane Doe/u });
	});

	it("keeps the refusal without another request and never restores the people on Back during an outage", async () => {
		member();
		const read = vi
			.fn<() => Response>()
			.mockReturnValueOnce(HttpResponse.json(directory("Jane Doe")))
			.mockReturnValueOnce(HttpResponse.json({ status: 403 }, { status: 403 }))
			.mockReturnValueOnce(HttpResponse.json({ status: 503 }, { status: 503 }));
		server.use(
			http.get("*/workspaces/acme/people", read),
			http.get("*/workspaces/globex/people", () => HttpResponse.json({ content: [] })),
		);
		const { queryClient, router } = renderRouteAtWithRouter(
			"/w/acme/people",
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
		const { queryKey } = peopleRead("acme");
		await act(async () => queryClient.invalidateQueries({ queryKey, exact: true }));
		await screen.findByText("You do not have access to people");
		await waitFor(() => expect(queryClient.getQueryData(queryKey)).toBeUndefined());
		expect(queryClient.getQueryState(queryKey)).toMatchObject({
			status: "error",
			error: { status: 403 },
			fetchStatus: "idle",
		});
		expect(read).toHaveBeenCalledTimes(2);

		await act(async () => router.history.push("/w/globex/people"));
		await screen.findByText(NONE);
		await act(async () => router.history.back());
		await screen.findByText(FAILED);
		expect(read).toHaveBeenCalledTimes(3);
		expect(queryClient.getQueryData(queryKey)).toBeUndefined();
		expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull();
		expect(screen.queryByText("Jane Doe")).toBeNull();
		expect(screen.queryByText(REFRESH_FAILED)).toBeNull();
		expect(screen.queryByText(NONE)).toBeNull();
	});

	it.each([401, 403, 404])(
		"hides the people when it is refused with %i, and offers no retry",
		async (status) => {
			await refreshWith(() =>
				HttpResponse.json(
					{ type: "about:blank", title: "Refused", status },
					{ status, headers: { "Content-Type": "application/problem+json" } },
				),
			);

			await waitFor(() => expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull());
			expect(screen.queryByText("Jane Doe")).toBeNull();
			expect(screen.queryByText(REFRESH_FAILED)).toBeNull();
			expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		},
	);
});

describe("the people page", () => {
	it("offers a retry when the people cannot be read, and never says there are none", async () => {
		const user = userEvent.setup();
		member();
		server.use(
			http.get("*/workspaces/:workspaceSlug/people", () =>
				HttpResponse.json(directory("Jane Doe")),
			),
		);
		// Added last, so it answers first: the first read fails once and then reads.
		server.use(
			http.get(
				"*/workspaces/:workspaceSlug/people",
				() => new HttpResponse(null, { status: 503 }),
				{
					once: true,
				},
			),
		);
		renderRouteAtWithRouter("/w/acme/people");

		await screen.findByText(FAILED, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(NONE)).toBeNull();
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("link", { name: /^Jane Doe/u });
		expect(screen.queryByText(FAILED)).toBeNull();
	});

	it("says there are no people when the workspace has none", async () => {
		member();
		server.use(
			http.get("*/workspaces/:workspaceSlug/people", () => HttpResponse.json({ content: [] })),
		);
		renderRouteAtWithRouter("/w/acme/people");

		await screen.findByText(NONE, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(FAILED)).toBeNull();
	});

	it("shows neither the last workspace's people nor none when the next workspace's read fails", async () => {
		const user = userEvent.setup();
		member();
		server.use(
			http.get("*/workspaces/acme/people", () => HttpResponse.json(directory("Jane Doe"))),
			http.get("*/workspaces/globex/people", () => new HttpResponse(null, { status: 503 }), {
				once: true,
			}),
			http.get("*/workspaces/globex/people", () => HttpResponse.json(directory("Bob Smith"))),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);

		await act(async () => router.history.push("/w/globex/people"));
		await screen.findByText(FAILED, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull();
		expect(screen.queryByText("Jane Doe")).toBeNull();
		expect(screen.queryByText(NONE)).toBeNull();

		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("link", { name: /^Bob Smith/u });
		expect(screen.queryByText(FAILED)).toBeNull();
	});
});

it("reads its people when a link to it is pointed at, and opens on them", async () => {
	member();
	const reads: string[] = [];
	server.use(
		http.get("*/workspaces/globex/people", () => {
			reads.push("globex");
			return HttpResponse.json({ content: [] });
		}),
		http.get("*/workspaces/acme/people", () => {
			reads.push("acme");
			return HttpResponse.json(directory("Jane Doe"));
		}),
	);
	// The app's freshness: the page reuses the people that the hover read instead of reading them again.
	const { router } = renderRouteAtWithRouter(
		"/w/globex/people",
		testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
	);
	await screen.findByText(NONE, undefined, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(router.state.status).toBe("idle"), ROUTE_RENDER_WAIT);

	// What hover intent on a link to the page does.
	await act(async () => {
		await router.preloadRoute({
			to: "/w/$workspaceSlug/people",
			params: { workspaceSlug: "acme" },
		});
	});
	await waitFor(() => expect(reads).toStrictEqual(["globex", "acme"]));

	await act(async () => {
		await router.navigate({ to: "/w/$workspaceSlug/people", params: { workspaceSlug: "acme" } });
	});
	await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
	expect(reads).toStrictEqual(["globex", "acme"]);
});

it("keeps the name and place while following the server cursor", async () => {
	member();
	const user = userEvent.setup();
	const reads: URLSearchParams[] = [];
	const { content } = directory("Jane Two");
	server.use(
		http.get("*/workspaces/acme/places", () =>
			HttpResponse.json([
				{
					key: "org:one",
					kind: "ORGANIZATION",
					membersVisible: true,
					tool: "GITHUB",
					connections: [],
					reference: exampleReference({
						provider: "GITHUB",
						kind: "ORGANIZATION",
						id: "17",
						title: "Atlas",
					}),
				},
			]),
		),
		http.get(
			"*/workspaces/acme/people",
			({ request }) => {
				reads.push(new URL(request.url).searchParams);
				return HttpResponse.json({ ...directory("Jane Doe"), nextCursor: "a/b=3" });
			},
			{ once: true },
		),
		http.get("*/workspaces/acme/people", ({ request }) => {
			reads.push(new URL(request.url).searchParams);
			return HttpResponse.json({ content: content.map((row) => ({ ...row, key: "other.9" })) });
		}),
	);
	renderRouteAtWithRouter("/w/acme/people?place=org%3Aone&q=Jane");
	await user.click(
		await screen.findByRole("button", { name: "Show more people" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByRole("link", { name: /^Jane Two/u });
	screen.getByRole("link", { name: /^Jane Doe/u });
	expect(
		reads.map((params) => ["q", "place", "hidden", "cursor"].map((name) => params.get(name))),
	).toStrictEqual([
		["Jane", "org:one", "false", null],
		["Jane", "org:one", "false", "a/b=3"],
	]);
});

it("keeps the directory during a tools outage and hides it when the retry is refused", async () => {
	member();
	const user = userEvent.setup();
	server.use(http.get("*/workspaces/acme/people", () => HttpResponse.json(directory("Jane Doe"))));
	const { queryClient } = renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
	const queryKey = listToolsQueryKey({ path: { workspaceSlug: "acme" } });
	server.use(http.get("*/workspaces/acme/tools", () => new HttpResponse(null, { status: 503 })));
	await act(async () => queryClient.invalidateQueries({ queryKey, exact: true }));
	await screen.findByText("Couldn’t refresh filters");
	screen.getByRole("link", { name: /^Jane Doe/u });
	server.use(
		http.get("*/workspaces/acme/tools", () => HttpResponse.json({ status: 403 }, { status: 403 })),
	);
	await user.click(screen.getByRole("button", { name: "Retry" }));
	await screen.findByText("You do not have access to filters");
	expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull();
	await waitFor(() => expect(queryClient.getQueryData(queryKey)).toBeUndefined());
});

it("skips a restricted roster during preload", async () => {
	const read = vi.fn(() => HttpResponse.json(directory("Jane Doe")));
	server.use(
		http.get("*/workspaces/acme/places", () =>
			HttpResponse.json([{ key: "proj", membersVisible: false }]),
		),
		http.get("*/workspaces/acme/tools", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/people", read),
	);
	await preloadPeople(testQueryClient(), "acme", "proj");
	expect(read).not.toHaveBeenCalled();
});
it("discards refused people, places and tools even when the preload has no mounted page", async () => {
	const client = testQueryClient({ staleTime: 0 });
	const keys = [
		listToolsQueryKey({ path: { workspaceSlug: "acme" } }),
		listPlacesQueryKey({ path: { workspaceSlug: "acme" } }),
		peopleRead("acme").queryKey,
	];
	server.use(
		http.get("*/workspaces/acme/places", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/tools", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/people", () => HttpResponse.json(directory("Jane Doe"))),
	);
	await preloadPeople(client, "acme");
	for (const key of keys) {
		expect(client.getQueryData(key)).toBeDefined();
	}
	for (const status of [403, 503]) {
		server.use(
			http.get("*/workspaces/acme/places", () => HttpResponse.json({ status }, { status })),
			http.get("*/workspaces/acme/tools", () => HttpResponse.json({ status }, { status })),
			http.get("*/workspaces/acme/people", () => HttpResponse.json({ status }, { status })),
		);
		await preloadPeople(client, "acme");
		for (const key of keys) {
			expect(client.getQueryState(key)?.error).toMatchObject({ status });
			expect(client.getQueryData(key)).toBeUndefined();
		}
	}
});
