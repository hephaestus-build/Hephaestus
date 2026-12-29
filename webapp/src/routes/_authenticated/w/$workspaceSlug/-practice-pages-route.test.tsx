import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import { NOW, story } from "#screenshot-story";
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
		loadRouteCode(
			list,
			guide,
			add,
			"/w/orbit/practices/manage",
			"/w/orbit/practices/219/versions",
			"/w/orbit/practices/219/tests",
			"/w/orbit/practices/results",
			"/w/orbit/practices/calibration",
			"/w/orbit/admin/settings",
		),
	ROUTE_RENDER_WAIT.timeout,
);

it("takes a member from the workspace list to their guide and refuses Add practice", async () => {
	server.use(...practices("MEMBER"), ...workspace("MEMBER"));
	const adminList = vi.fn(() => HttpResponse.json({ status: 403 }, { status: 403 }));
	server.use(http.get("*/workspaces/orbit/practice-pages/admin", adminList));
	const reviewOverview = vi.fn(() => HttpResponse.json({ status: 403 }, { status: 403 }));
	server.use(http.get("*/workspaces/orbit/practices/reviews/overview", reviewOverview));
	const { router } = renderRouteAtWithRouter(add);
	const link = await screen.findByRole(
		"link",
		{ name: "State how to verify the change" },
		ROUTE_RENDER_WAIT,
	);
	expect(router.state.location.pathname).toBe("/w/orbit/practices");
	expect(screen.queryByRole("link", { name: "Manage" })).toBeNull();
	await userEvent.click(link);
	await screen.findByRole("heading", { name: "State how to verify the change" }, ROUTE_RENDER_WAIT);
	await screen.findByRole("button", { name: "See your full history" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe(guide);
	expect(screen.queryByRole("link", { name: "Workflow" })).toBeNull();
	expect(screen.queryByRole("heading", { name: "In real reviews" })).toBeNull();
	expect(reviewOverview).not.toHaveBeenCalled();
	expect(adminList).not.toHaveBeenCalled();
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
			failedReviews: {},
			failedFeedback: {},
			withheldFeedback: {},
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
	await screen.findByRole("link", { name: "Manage" }, ROUTE_RENDER_WAIT);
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
	const user = userEvent.setup();
	const instructions = await screen.findByRole(
		"textbox",
		{ name: "What to look for" },
		ROUTE_RENDER_WAIT,
	);
	await user.type(instructions, " Check the verification command.");
	await user.click(screen.getByRole("button", { name: "Save draft" }));
	const publish = await screen.findByRole("button", { name: "Publish version" }, ROUTE_RENDER_WAIT);
	expect(screen.getAllByText("Version 7 · In use").length).toBeGreaterThan(0);
	expect(screen.getByText(/Publishing makes this version available/u)).not.toBeNull();
	expect(publish.hasAttribute("disabled")).toBe(true);
	expect(screen.getByRole("button", { name: "Test workflow" }).hasAttribute("disabled")).toBe(
		false,
	);
	await user.click(screen.getByRole("checkbox", { name: "Publish without a test" }));
	expect(publish.hasAttribute("disabled")).toBe(false);
	await user.click(publish);
	const useVersion = await screen.findByRole(
		"button",
		{ name: "Use this version" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.getAllByText("Version 7 · In use").length).toBeGreaterThan(0);
	expect(
		screen.getByText("Select “Use this version” to apply it to future reviews."),
	).not.toBeNull();
	await user.click(useVersion);
	await screen.findAllByText("Version 8 · In use", undefined, ROUTE_RENDER_WAIT);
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
	await user.click(await screen.findByRole("link", { name: "Manage" }, ROUTE_RENDER_WAIT));
	await screen.findByRole("heading", { name: "Manage practices" }, ROUTE_RENDER_WAIT);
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
	const pendingList = await screen.findByRole("list", { name: "Practices that will change" });
	expect(pendingList.textContent).toContain("Workspace default → On request");
	expect(pendingList.textContent).toContain("Stop posting feedback on the work");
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

it("takes the selected practice versions through a saved comparison on the same work", async ({
	onTestFinished,
}) => {
	vi.useFakeTimers({ toFake: ["Date"], now: NOW });
	onTestFinished(() => {
		vi.useRealTimers();
	});
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	const { router } = renderRouteAtWithRouter("/w/orbit/practices/219/versions?version=21902");
	const user = userEvent.setup();
	for (const name of ["Compare versions", /Choose work 52/u, "Review plan", "Start tests"]) {
		await user.click(await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT));
	}
	await screen.findByText("The check stops after the first step.", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByText("The check names the expected screen.")).not.toBeNull();
	expect(router.state.location.pathname).toBe("/w/orbit/practices/219/tests");
	expect(router.state.location.search).toMatchObject({ version: "21902", compare: true });
	await user.click(screen.getByRole("button", { name: "Compare saved cases" }));
	await screen.findByText("1 not tested yet", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getAllByText("Not tested")).toHaveLength(2);
	expect(screen.getByRole("columnheader", { name: "Version 7 · In use" })).not.toBeNull();
	expect(screen.getByRole("columnheader", { name: "Version 8 · Published" })).not.toBeNull();
	expect(screen.getAllByText("No expected answer")).toHaveLength(2);
	await user.click(screen.getByRole("button", { name: "Only changes" }));
	expect(screen.queryByText("Not tested")).toBeNull();
	await user.click(screen.getByRole("button", { name: "Restore keyboard focus" }));
	await screen.findByText("The check stops after the first step.");
	await user.click(screen.getByRole("button", { name: "Review version 8" }));
	await waitFor(() =>
		expect(router.state.location.pathname).toBe("/w/orbit/practices/219/versions"),
	);
	expect(router.state.location.search.version).toBe("21902");
});

it("keeps the window from results through calibration and opens the test for that practice", async () => {
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	const { router } = renderRouteAtWithRouter("/w/orbit/practices/results?range=7d");
	const user = userEvent.setup();
	await user.click(await screen.findByRole("link", { name: "Calibration" }, ROUTE_RENDER_WAIT));
	const row = await screen.findByRole(
		"row",
		{ name: /State how to verify the change/u },
		ROUTE_RENDER_WAIT,
	);
	expect(router.state.location.search).toMatchObject({ range: "7d" });
	await user.click(within(row).getByRole("link", { name: "Test workflow" }));
	await waitFor(
		() => expect(router.state.location.pathname).toBe("/w/orbit/practices/214/tests"),
		ROUTE_RENDER_WAIT,
	);
	expect(router.state.location.search).toMatchObject({ startTest: true });
});

it("lets members clear their practice group filter", async () => {
	server.use(...practices("MEMBER"), ...workspace("MEMBER"));
	const { router } = renderRouteAtWithRouter(list);
	const user = userEvent.setup();
	await user.click(
		await screen.findByRole("combobox", { name: "Practice group" }, ROUTE_RENDER_WAIT),
	);
	await user.click(await screen.findByRole("option", { name: "Packaging work for review" }));
	await waitFor(() => expect(router.state.location.search.practiceGroup).toBeDefined());
	await user.click(screen.getByRole("button", { name: "Reset" }));
	await waitFor(() => expect(router.state.location.search.practiceGroup).toBeUndefined());
});

it("does not substitute the newest proposal when the requested version is gone", async () => {
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	renderRouteAtWithRouter("/w/orbit/practices/219/versions?version=21999");
	await screen.findByText("We could not find versions", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: "Use this version" })).toBeNull();
	expect(screen.queryByRole("button", { name: "Dismiss version" })).toBeNull();
});
