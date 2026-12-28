import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";
import { releaseProposal } from "@/areas/practices/admin/practices/fixtures";
import { removedPackage } from "@/components/practice-vocabulary/practice-package-fixtures";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";

import {
	getPracticeGuidanceOptions,
	listPracticeReleasesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { PracticeReleaseProposal } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { definitionOf } from "@/mocks/fixtures/practice";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	renderRouteAt,
	testQueryClient,
} from "@/test/router-harness";

import { practiceSetupHandlers, wireGuidance, wirePractice } from "./-practice-server";

beforeAll(
	async () => loadRouteCode("/w/acme/admin/practices", "/w/acme/admin/practices/releases"),
	ROUTE_RENDER_WAIT.timeout,
);

const base = definitionOf({ name: "Explain the change", criteria: "Earlier criteria" });

const proposal: Wire<PracticeReleaseProposal> = {
	...releaseProposal(),
	packageChanges: removedPackage,
	practiceSlug: "explain-the-change",
	currentVersionId: "801",
	base,
	current: { ...base, criteria: "Our criteria" },
	offered: { ...base, criteria: "New catalog criteria" },
	offeredDigest: "sha256:offered",
	etag: "reviewed-offer",
	fields: [
		{
			field: "CRITERIA",
			changedLocally: true,
			suggestion: "CURRENT",
			offeredChanged: true,
			conflict: true,
		},
	],
};

const accepted = wirePractice({
	slug: proposal.practiceSlug,
	definition: proposal.offered,
	versionId: "802",
	versionNumber: 2,
});

beforeEach(() => {
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/releases", () => HttpResponse.json([proposal])),
		http.post("*/workspaces/:workspaceSlug/practices/releases/:slug/preview", () =>
			HttpResponse.json({ ...proposal, etag: "merged-preview" }),
		),
		...practiceSetupHandlers(),
	);
});

it("names Catalog updates the same from Practice setup, on its page, and on the way back", async () => {
	renderRouteAt("/w/acme/admin/practices");
	const open = await screen.findByRole("link", { name: "Catalog updates (1)" }, ROUTE_RENDER_WAIT);
	expect(open.getAttribute("href")).toBe("/w/acme/admin/practices/releases");

	fireEvent.click(open);
	await screen.findByRole("heading", { name: "Catalog updates", level: 1 }, ROUTE_RENDER_WAIT);
	const back = screen.getByRole("link", { name: "Back to practice setup" });
	expect(back.getAttribute("href")).toBe("/w/acme/admin/practices");
});

it("accepts a workspace update with explicit field choice and the reviewed version", async () => {
	const queryClient = testQueryClient();
	const guidanceOptions = {
		...getPracticeGuidanceOptions({
			path: { workspaceSlug: "acme", practiceSlug: proposal.practiceSlug },
		}),
		staleTime: 30_000,
	};
	queryClient.setQueryData(
		guidanceOptions.queryKey,
		wireGuidance(proposal.practiceSlug, "Earlier guide"),
	);
	let receivedTag: string | null = null;
	let receivedBody: unknown;
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
			HttpResponse.json(wireGuidance(proposal.practiceSlug, "Adopted guide")),
		),
		http.put("*/workspaces/:workspaceSlug/practices/releases/:slug", async ({ request }) => {
			receivedTag = request.headers.get("if-match");
			receivedBody = await request.json();
			server.use(
				http.get("*/workspaces/:workspaceSlug/practices/releases", () => HttpResponse.json([])),
			);
			return HttpResponse.json([accepted]);
		}),
	);
	renderRouteAt("/w/acme/admin/practices/releases", queryClient);

	const choices = await screen.findByRole(
		"radiogroup",
		{ name: "Use a version for Review criteria" },
		ROUTE_RENDER_WAIT,
	);
	screen.getByText("Accepting removes the workflow package from this practice");
	screen.getByText("workflow.ts");
	expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
		"disabled",
		true,
	);
	fireEvent.click(within(choices).getByRole("radio", { name: "Proposed" }));
	await waitFor(() =>
		expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
			"disabled",
			false,
		),
	);
	fireEvent.click(screen.getByRole("button", { name: "Accept selected fields" }));

	await waitFor(() => expect(receivedTag).toBe('"merged-preview"'));
	expect(receivedBody).toStrictEqual({
		choices: { CRITERIA: "OFFERED" },
		workflowChoice: "OFFERED",
		targets: [{ practiceSlug: proposal.practiceSlug, expectedVersionId: "801" }],
		confirmNotTested: false,
	});
	await screen.findByText("No updates to review", undefined, ROUTE_RENDER_WAIT);
	await expect(queryClient.query(guidanceOptions)).resolves.toMatchObject({
		guide: { markdown: "Adopted guide" },
	});
});

const decisions = [
	{
		decision: "accept",
		replacement: { practiceSlug: "small-commits" },
		action: "Accept selected fields",
		progress: "Accepting selected fields…",
		other: "Decline this update",
		success: "Practice update accepted",
	},
	{
		decision: "decline",
		replacement: { etag: "newer-offer" },
		action: "Decline this update",
		progress: "Declining update…",
		other: "Accept selected fields",
		success: "Practice update declined",
	},
];

it.each(decisions)(
	"keeps $decision pending until the updated inbox arrives",
	async ({ replacement, action, progress, other, success }) => {
		const queryClient = testQueryClient();
		const refreshed = deferred<Response>();
		let refreshes = 0;
		server.use(
			http.get(
				"*/workspaces/:workspaceSlug/practices/releases",
				() => HttpResponse.json([proposal]),
				{
					once: true,
				},
			),
			http.get("*/workspaces/:workspaceSlug/practices/releases", async () => {
				refreshes += 1;
				return refreshed.promise;
			}),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
				HttpResponse.json(wireGuidance(proposal.practiceSlug, "Adopted guide")),
			),
			http.put("*/workspaces/:workspaceSlug/practices/releases/:slug", () =>
				HttpResponse.json([accepted]),
			),
			http.delete(
				"*/workspaces/:workspaceSlug/practices/releases/:slug",
				() => new HttpResponse(null, { status: 204 }),
			),
		);
		renderRouteAt("/w/acme/admin/practices/releases", queryClient);
		const choices = await screen.findByRole(
			"radiogroup",
			{ name: "Use a version for Review criteria" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(within(choices).getByRole("radio", { name: "Proposed" }));
		await waitFor(() =>
			expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
				"disabled",
				false,
			),
		);
		fireEvent.click(
			screen.getByRole("button", {
				name: action,
			}),
		);
		try {
			await waitFor(() => expect(refreshes).toBe(1));
			expect(screen.getByRole("button", { name: progress }).getAttribute("aria-disabled")).toBe(
				"true",
			);
			expect(
				screen.getByRole("button", {
					name: other,
				}),
			).toHaveProperty("disabled", true);
			expect(
				within(choices).getByRole("radio", { name: "Proposed" }).getAttribute("aria-disabled"),
			).toBe("true");
			// A second cache update can land while the mutation is still waiting for its own refresh.
			// Vary one part of the identity at a time so either missing comparison fails this test.
			const next = {
				...proposal,
				...replacement,
				offered: { ...proposal.offered, name: "Another update" },
			};
			await act(async () => {
				queryClient.setQueryData(
					listPracticeReleasesQueryKey({
						path: { workspaceSlug: "acme" },
						query: { includeDeclined: false },
					}),
					[next],
				);
			});
			await screen.findByRole("heading", { name: "Another update" }, ROUTE_RENDER_WAIT);
			expect(screen.queryByRole("button", { name: progress })).toBeNull();
			expect(screen.getByRole("button", { name: "Decline this update" })).toHaveProperty(
				"disabled",
				true,
			);
			const nextChoice = screen.getByRole("radio", { name: "Proposed" });
			expect(nextChoice.getAttribute("aria-disabled")).toBe("true");
			expect(nextChoice.getAttribute("aria-checked")).toBe("false");
			await act(async () => {
				refreshed.resolve(HttpResponse.json([]));
			});
			await screen.findByText("No updates to review", undefined, ROUTE_RENDER_WAIT);
			await screen.findByText(success);
		} finally {
			refreshed.resolve(HttpResponse.json([]));
		}
	},
);

it.each(decisions)(
	"keeps a saved $decision decision successful when the inbox refresh fails",
	async ({ action, success }) => {
		server.use(
			http.get(
				"*/workspaces/:workspaceSlug/practices/releases",
				() => HttpResponse.json([proposal]),
				{ once: true },
			),
			http.get("*/workspaces/:workspaceSlug/practices/releases", () =>
				HttpResponse.json({ status: 503 }, { status: 503 }),
			),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
				HttpResponse.json(wireGuidance(proposal.practiceSlug, "Adopted guide")),
			),
			http.put("*/workspaces/:workspaceSlug/practices/releases/:slug", () =>
				HttpResponse.json([accepted]),
			),
			http.delete(
				"*/workspaces/:workspaceSlug/practices/releases/:slug",
				() => new HttpResponse(null, { status: 204 }),
			),
		);
		renderRouteAt("/w/acme/admin/practices/releases");
		const choices = await screen.findByRole(
			"radiogroup",
			{ name: "Use a version for Review criteria" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(within(choices).getByRole("radio", { name: "Proposed" }));
		await waitFor(() =>
			expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
				"disabled",
				false,
			),
		);
		fireEvent.click(
			screen.getByRole("button", {
				name: action,
			}),
		);
		await screen.findByText("We could not load catalog updates", undefined, ROUTE_RENDER_WAIT);
		await screen.findByText(success);
		expect(screen.queryByText("We could not accept the update")).toBeNull();
		expect(screen.queryByText("We could not decline the update")).toBeNull();
	},
);

it("starts with fresh choices when switching between cached workspaces", async () => {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
		),
	);
	const { router } = renderRouteAtWithRouter("/w/other/admin/practices/releases");
	const change = async (workspaceSlug: string) => {
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/admin/practices/releases",
				params: { workspaceSlug },
			});
		});
	};
	await screen.findByRole(
		"radiogroup",
		{ name: "Use a version for Review criteria" },
		ROUTE_RENDER_WAIT,
	);
	await change("acme");
	await screen.findByRole(
		"radiogroup",
		{ name: "Use a version for Review criteria" },
		ROUTE_RENDER_WAIT,
	);
	fireEvent.click(screen.getByRole("radio", { name: "Proposed" }));
	await waitFor(() =>
		expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
			"disabled",
			false,
		),
	);
	expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
		"disabled",
		false,
	);
	await change("other");
	expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
		"disabled",
		true,
	);
});

it("declines the original offer and reopens it without changing the practice", async () => {
	const writes: unknown[] = [];
	server.use(
		http.get("*/workspaces/acme/practices/releases", () => HttpResponse.json([proposal]), {
			once: true,
		}),
		http.get("*/workspaces/acme/practices/releases", () => HttpResponse.json([]), { once: true }),
		http.get("*/workspaces/acme/practices/releases", ({ request }) => {
			expect(new URL(request.url).searchParams.get("includeDeclined")).toBe("true");
			return HttpResponse.json([
				{
					...proposal,
					pending: false,
					etag: "after-decline",
					fields: [{ ...proposal.fields[0], offeredChanged: false, conflict: false }],
				},
			]);
		}),
		http.delete("*/workspaces/acme/practices/releases/:slug", ({ request }) => {
			writes.push([
				request.headers.get("If-Match"),
				new URL(request.url).searchParams.get("expectedVersionId"),
			]);
			return new HttpResponse(null, { status: 204 });
		}),
	);
	renderRouteAt("/w/acme/admin/practices/releases");
	fireEvent.click(
		await screen.findByRole("button", { name: "Decline this update" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("No updates to review", {}, ROUTE_RENDER_WAIT);
	fireEvent.click(screen.getByRole("button", { name: "Review again" }));
	await screen.findByText("Available again");
	expect(screen.queryByRole("button", { name: "Decline this update" })).toBeNull();
	const choices = screen.getByRole("radiogroup", { name: "Use a version for Review criteria" });
	fireEvent.click(within(choices).getByRole("radio", { name: "Proposed" }));
	await waitFor(() =>
		expect(screen.getByRole("button", { name: "Accept selected fields" })).toHaveProperty(
			"disabled",
			false,
		),
	);
	expect(writes).toStrictEqual([['"reviewed-offer"', "801"]]);
});

it("requires a reason and explicit confirmation for the selected mix, and keeps text on refusal", async () => {
	const writes: unknown[] = [];
	server.use(
		http.post("*/workspaces/acme/practices/releases/:slug/preview", () =>
			HttpResponse.json({
				...proposal,
				etag: "mixed",
				mixed: true,
				targets: proposal.targets.map((row) => ({
					...row,
					needsExpectation: true,
					mixed: true,
					testState: "NOT_TESTED",
				})),
			}),
		),
		http.put("*/workspaces/acme/practices/releases/:slug", async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json(
				{ status: 422, detail: "The workflow needs a model." },
				{ status: 422 },
			);
		}),
	);
	renderRouteAt("/w/acme/admin/practices/releases");
	const choices = await screen.findByRole(
		"radiogroup",
		{ name: "Use a version for Review criteria" },
		ROUTE_RENDER_WAIT,
	);
	fireEvent.click(within(choices).getByRole("radio", { name: "Proposed" }));
	const box = await screen.findByRole("textbox", { name: /Reason for/u });
	fireEvent.click(screen.getByRole("radio", { name: "Yes" }));
	fireEvent.change(box, { target: { value: "  No change in meaning.  " } });
	const accept = screen.getByRole("button", { name: "Accept selected fields" });
	expect(accept).toHaveProperty("disabled", true);
	fireEvent.click(screen.getByRole("checkbox", { name: "Use this combination without a test" }));
	fireEvent.click(accept);
	await screen.findByText("The workflow needs a model.");
	expect(screen.getByRole("textbox", { name: /Reason for/u })).toBe(box);
	expect(box).toHaveProperty("value", "  No change in meaning.  ");
	expect(writes).toStrictEqual([
		{
			choices: { CRITERIA: "OFFERED" },
			workflowChoice: "OFFERED",
			confirmNotTested: true,
			targets: [
				{
					practiceSlug: proposal.practiceSlug,
					expectedVersionId: "801",
					expectation: "SAME",
					reason: "No change in meaning.",
				},
			],
		},
	]);
});

it("shows only the package changes for the selected workflow", async () => {
	renderRouteAt("/w/acme/admin/practices/releases");
	await screen.findByText("workflow.ts", {}, ROUTE_RENDER_WAIT);
	fireEvent.click(screen.getByRole("radio", { name: /Current · Standard/u }));
	expect(screen.queryByText("workflow.ts")).toBeNull();
});

const revisedOffer = {
	...proposal,
	currentVersionId: "803",
	etag: "updated",
	offeredDigest: "sha256:newer",
	targets: proposal.targets.map((row) => ({ ...row, expectedVersionId: "803" })),
	fields: proposal.fields.map((field) => ({ ...field, conflict: false })),
};
it.each([
	{ status: 409, first: { status: 409, detail: "The practice changed." } },
	{ status: 200, first: revisedOffer },
])(
	"refreshes the offer before retrying an outdated preview ($status)",
	async ({ status, first }) => {
		const previews: unknown[] = [];
		server.use(
			http.get("*/workspaces/acme/practices/releases", () => HttpResponse.json([proposal]), {
				once: true,
			}),
			http.get("*/workspaces/acme/practices/releases", () => HttpResponse.json([revisedOffer])),
			http.post(
				"*/workspaces/acme/practices/releases/:slug/preview",
				() => HttpResponse.json(first, { status }),
				{ once: true },
			),
			http.post("*/workspaces/acme/practices/releases/:slug/preview", async ({ request }) => {
				previews.push(await request.json());
				return HttpResponse.json(revisedOffer);
			}),
		);
		renderRouteAt("/w/acme/admin/practices/releases");
		const choices = await screen.findByRole(
			"radiogroup",
			{ name: "Use a version for Review criteria" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(within(choices).getByRole("radio", { name: "Proposed" }));
		const retry = await screen.findByRole("button", { name: "Retry" });
		const accept = screen.getByRole("button", { name: "Accept selected fields" });
		expect(accept).toHaveProperty("disabled", true);
		fireEvent.click(retry);
		await waitFor(() => expect(accept).toHaveProperty("disabled", false));
		expect(previews.at(-1)).toMatchObject({
			targets: [{ practiceSlug: proposal.practiceSlug, expectedVersionId: "803" }],
		});
	},
);

it("leaves out the test badge for a changed check that matches the catalog", async () => {
	server.use(
		http.post("*/workspaces/acme/practices/releases/:slug/preview", () =>
			HttpResponse.json({
				...proposal,
				checkChanged: true,
				testState: "NOT_NEEDED",
				needsExpectation: true,
				targets: proposal.targets.map((target) => ({
					...target,
					needsExpectation: true,
					testState: "NOT_NEEDED",
				})),
			}),
		),
	);
	renderRouteAt("/w/acme/admin/practices/releases");
	const choices = await screen.findByRole(
		"radiogroup",
		{ name: "Use a version for Review criteria" },
		ROUTE_RENDER_WAIT,
	);
	fireEvent.click(within(choices).getByRole("radio", { name: "Proposed" }));
	await screen.findByText(/The check changes/u);
	expect(screen.queryByText("No test needed")).toBeNull();
});
