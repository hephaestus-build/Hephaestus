import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import { story } from "#screenshot-story";
import { handlers as practices, orbitPracticeSlug } from "#screenshot/areas/practices";
import { handlers as workspace } from "#screenshot/workspace";
import type { ReviewOverview } from "@/api/types.gen";
import { zChangePracticeSendingRequest } from "@/api/zod.gen";
import type { Wire } from "@/lib/dates";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const list = "/w/orbit/practices?view=workspace";
const guide = "/w/orbit/practices/214";
const add = "/w/orbit/practices/new";

beforeAll(
	async () =>
		loadRouteCode(list, guide, add, "/w/orbit/practices/219/versions", "/w/orbit/admin/settings"),
	ROUTE_RENDER_WAIT.timeout,
);

it("takes a member from the workspace list to their guide and refuses Add practice", async () => {
	server.use(...practices("MEMBER"), ...workspace("MEMBER"));
	const reviewOverview = vi.fn(() => HttpResponse.json({ status: 403 }, { status: 403 }));
	server.use(http.get("*/workspaces/orbit/practices/reviews/overview", reviewOverview));
	const { router } = renderRouteAtWithRouter(add);
	const link = await screen.findByRole(
		"link",
		{ name: "State how to verify the change" },
		ROUTE_RENDER_WAIT,
	);
	expect(router.state.location.pathname).toBe("/w/orbit/practices");
	expect(screen.queryByRole("button", { name: "Edit list" })).toBeNull();
	await userEvent.click(link);
	await screen.findByRole("heading", { name: "State how to verify the change" }, ROUTE_RENDER_WAIT);
	await screen.findByRole("button", { name: "See your full history" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe(guide);
	expect(screen.queryByRole("link", { name: "Workflow" })).toBeNull();
	expect(screen.queryByRole("heading", { name: "In real reviews" })).toBeNull();
	expect(reviewOverview).not.toHaveBeenCalled();
	expect(screen.getByRole("link", { name: "Your feedback" })).not.toBeNull();
});

it("lets a workspace admin open the waiting version on its practice", async () => {
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	renderRouteAtWithRouter("/w/orbit/practices/219/versions");
	await screen.findByRole("button", { name: "Use this version" }, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("link", { name: "Workflow" })).not.toBeNull();
	expect(screen.getByRole("heading", { name: "Version 8" })).not.toBeNull();
});

it("keeps the result counts and case links the same from the workspace list to the guide", async () => {
	const { name } = story.feedback.verify.practice;
	const slug = orbitPracticeSlug(story.feedback.verify.practice.slug);
	const windows = new Set<number>();
	const reviewing = http.get("*/workspaces/orbit/practices/reviews/overview", ({ request }) => {
		const query = new URL(request.url).searchParams;
		const from = String(query.get("from"));
		const to = String(query.get("to"));
		windows.add((Date.parse(to) - Date.parse(from)) / 86_400_000);
		return HttpResponse.json({
			bucket: "DAY",
			buckets: [],
			workKinds: {},
			feedback: null,
			from,
			results: null,
			resultsMarkedIncorrect: null,
			reviews: { cancelled: 0, complete: 0, failed: 0, partial: 0, queued: 0, running: 0 },
			to,
			practices: [
				{
					practiceSlug: slug,
					practiceName: name,
					group: null,
					results: { met: 6, notMet: 2, couldNotDetermine: 0, doesNotApply: 0 },
					feedback: {
						delivered: 1,
						withheld: 0,
						ready: 0,
						rejected: 0,
						failed: 0,
						replaced: 0,
						unconfirmed: 0,
					},
					resultsMarkedIncorrect: 0,
				},
			],
		} satisfies Wire<ReviewOverview>);
	});
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	server.use(reviewing);
	renderRouteAtWithRouter(list);
	const link = await screen.findByRole("link", { name: "2 not met results" }, ROUTE_RENDER_WAIT);
	const href = link.getAttribute("href");
	expect(href).toContain(slug);
	expect(href).toContain("NOT_MET");
	expect(href).toContain("utcDates=true");
	await expect(screen.findAllByText("No results in 30 days")).resolves.not.toHaveLength(0);
	await userEvent.click(screen.getByRole("link", { name }));
	const periods = await screen.findAllByRole(
		"link",
		{ name: "2 not met results" },
		ROUTE_RENDER_WAIT,
	);
	expect(periods).toHaveLength(2);
	expect(periods[0]?.getAttribute("href")).toBe(href);
	const totals = screen.getAllByRole("link", { name: /^(?:8 results|1 feedback)$/u });
	expect(
		totals.map((total) => total.getAttribute("href")?.includes("utcDates=true")),
	).toStrictEqual([true, true, true, true]);
	expect(windows).toStrictEqual(new Set([30]));
});

it("opens the admin practice list for an instance admin without reading member data", async () => {
	const memberRead = vi.fn(() => HttpResponse.json({ status: 403 }, { status: 403 }));
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/workspaces/orbit/practice-pages", memberRead),
		http.get("*/workspaces/orbit/practice-pages/214", memberRead),
		http.get("*/workspaces/orbit/practices/workspace-overview", memberRead),
		...practices("MEMBER", true),
		...workspace("MEMBER", true),
	);
	const { router } = renderRouteAtWithRouter("/w/orbit/practices?view=yours");
	await screen.findByRole("button", { name: "Edit list" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.search.view).toBe("workspace");
	expect(screen.queryByRole("link", { name: "Yours" })).toBeNull();
	await userEvent.click(
		await screen.findByRole("link", { name: "State how to verify the change" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByRole("link", { name: "Workflow" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("link", { name: "Your feedback" })).toBeNull();
	expect(memberRead).not.toHaveBeenCalled();
});

it("routes a suspended workspace to Settings before reading any practice", async () => {
	const practiceRead = vi.fn(() => HttpResponse.json([]));
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("orbit", { status: "SUSPENDED" })]),
		),
		http.get("*/workspaces/orbit/practice-pages/admin", practiceRead),
		http.get("*/workspaces/orbit/practice-pages/214/admin", practiceRead),
		...workspace("ADMIN"),
	);
	const { router } = renderRouteAtWithRouter(guide);
	await waitFor(
		() => expect(router.state.location.pathname).toBe("/w/orbit/admin/settings"),
		ROUTE_RENDER_WAIT,
	);
	expect(practiceRead).not.toHaveBeenCalled();
});

it("keeps the active version in use while an admin saves and publishes an edit", async () => {
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	renderRouteAtWithRouter(`${guide}/workflow`);
	const edit = await screen.findByRole("button", { name: "Edit instructions" }, ROUTE_RENDER_WAIT);
	const user = userEvent.setup();
	await user.click(edit);
	const instructions = screen.getByRole("textbox", { name: "Instructions" });
	await user.type(instructions, " Check the verification command.");
	await user.click(screen.getByRole("button", { name: "Save draft" }));
	const publish = await screen.findByRole("button", { name: "Publish version" }, ROUTE_RENDER_WAIT);
	expect(screen.getAllByText("In use · Version 7").length).toBeGreaterThan(0);
	await user.click(screen.getByRole("checkbox", { name: "Publish without a test" }));
	await user.click(publish);
	const useVersion = await screen.findByRole(
		"button",
		{ name: "Use this version" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.getAllByText("In use · Version 7").length).toBeGreaterThan(0);
	await user.click(useVersion);
	await screen.findByText("In use · Version 8", undefined, ROUTE_RENDER_WAIT);
});

it("previews a group's sending changes and undoes each practice's earlier setting", async () => {
	const changes: unknown[] = [];
	server.use(
		http.patch("*/workspaces/orbit/practices/feedback-modes", async ({ request }) => {
			changes.push(await request.json());
			return new HttpResponse(null, { status: 204 });
		}),
		...practices("ADMIN"),
		...workspace("ADMIN"),
	);
	renderRouteAtWithRouter(list);
	const user = userEvent.setup();
	await user.click(
		await screen.findByRole(
			"button",
			{ name: "Group actions for Packaging work for review" },
			ROUTE_RENDER_WAIT,
		),
	);
	await user.click(
		await screen.findByRole("menuitem", { name: "Change sending for all 3 practices" }),
	);
	await user.click(screen.getByRole("radio", { name: "On request" }));
	expect(
		(await screen.findByRole("list", { name: "Practices that will change" })).textContent,
	).toContain("Workspace default → On request");
	await user.click(screen.getByRole("button", { name: "Apply sending changes" }));
	await user.click(await screen.findByRole("button", { name: "Undo sending changes" }));
	await waitFor(() => expect(changes).toHaveLength(2));
	const applied = zChangePracticeSendingRequest.parse(changes[0]);
	const reverted = zChangePracticeSendingRequest.parse(changes[1]);
	expect(reverted.settingsEtag).toBe(applied.settingsEtag);
	expect(reverted.changes).toStrictEqual(
		applied.changes.map((change) => ({ ...change, expected: change.next, next: change.expected })),
	);
});

it("retains a work kind this client does not recognize until the person clears it", async () => {
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	const { router } = renderRouteAtWithRouter(`${list}&practiceKind=lab.protocol`);
	await screen.findByText("No matching practices", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("combobox", { name: "Work type" }).textContent).toContain("Other work");
	expect(router.state.location.search.practiceKind).toBe("lab.protocol");
	await userEvent.click(screen.getByRole("button", { name: "Clear filters" }));
	await screen.findByRole("link", { name: "State how to verify the change" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.search.practiceKind).toBeUndefined();
});
