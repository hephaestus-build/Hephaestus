import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, expect, it } from "vitest";

import type {
	FeedbackSettings,
	MentoringDeliverySummary,
	UpdatePracticeSettingsRequest,
} from "@/api/types.gen";
import { practiceSettings } from "@/areas/practices/admin/practices/review/fixtures";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const page = "/w/acme/mentoring";
const api = "*/workspaces/acme";

beforeAll(async () => loadRouteCode(page), ROUTE_RENDER_WAIT.timeout);

function serveFeedback() {
	const summary: Wire<MentoringDeliverySummary> = {
		postedByDay: [{ day: "2026-10-19", count: 1 }],
		publicOutcomes: [{ state: "DELIVERED", currentCount: 1, previousCount: 2 }],
		current: {
			from: "2026-10-13T00:00:00Z",
			to: "2026-10-20T00:00:00Z",
			stages: [{ stage: "SENT", pieces: 5 }, { stage: "WITHHELD" }],
			withholdingReasons: [],
		},
		previous: {
			from: "2026-10-06T00:00:00Z",
			to: "2026-10-13T00:00:00Z",
			stages: [],
			withholdingReasons: [],
		},
		openFailures: [
			{
				count: 2,
				description: "Comment delivery failed",
				reason: "GITHUB/FAILED",
				oldestFailure: "2026-10-10T00:00:00Z",
			},
		],
	};
	const commentRequests: URL[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(api, () => HttpResponse.json(workspaceListItem("acme"))),
		http.get(`${api}/overview`, () => HttpResponse.json({ checkedAt: "2026-10-20T00:00:00Z" })),
		http.get("*/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		...new ConversationFake("acme").handlers(),
		http.get(`${api}/practices/definition-options`, () => HttpResponse.json({ itemTypes: [] })),
		http.get(`${api}/practice-settings`, () => HttpResponse.json(practiceSettings())),
		http.get(`${api}/feedback-settings`, () =>
			HttpResponse.json({ etag: '"3"', deliveryStatus: "ACTIVE" }),
		),
		http.get(`${api}/practices`, () => HttpResponse.json([])),
		http.get(`${api}/practices/reviews/feedback/delivery-summary`, () =>
			HttpResponse.json(summary),
		),
		http.get(`${api}/practices/reviews/feedback/comments`, ({ request }) => {
			commentRequests.push(new URL(request.url));
			return HttpResponse.json({
				content: [],
				page: 0,
				size: 25,
				totalElements: 0,
				totalPages: 0,
			});
		}),
		...reviewHandlers(),
	);
	return commentRequests;
}

it("stops and starts new feedback while delivery counts stay available", async () => {
	serveFeedback();
	let settings: FeedbackSettings = { etag: '"3"', deliveryStatus: "ACTIVE" };
	const writes: [string | null, FeedbackSettings["deliveryStatus"]][] = [];
	server.use(
		http.get(`${api}/feedback-settings`, () => HttpResponse.json(settings)),
		http.patch<never, Pick<FeedbackSettings, "deliveryStatus">>(
			`${api}/feedback-settings`,
			async ({ request }) => {
				const { deliveryStatus } = await request.json();
				writes.push([request.headers.get("If-Match"), deliveryStatus]);
				settings = { etag: `"${3 + writes.length}"`, deliveryStatus };
				return HttpResponse.json(settings);
			},
		),
	);
	const user = userEvent.setup();
	renderRouteAt(page);

	await user.click(
		await screen.findByRole("button", { name: "Stop sending feedback" }, ROUTE_RENDER_WAIT),
	);
	await user.click(await screen.findByRole("button", { name: "Start again" }, ROUTE_RENDER_WAIT));
	await screen.findByRole("button", { name: "Stop sending feedback" }, ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([
		['"3"', "PAUSED"],
		['"4"', "ACTIVE"],
	]);
	await screen.findByText("Hephaestus sent 5 pieces of private feedback.");
});

it("replaces a saved legacy default and saves the workspace's copy choice with its ETag", async () => {
	serveFeedback();
	let settings = practiceSettings({
		defaultFeedbackMode: "ON_REQUEST",
		defaultFeedbackModeOverride: "ON_REQUEST",
	});
	const updates = [
		practiceSettings({ etag: '"1"', defaultFeedbackModeOverride: "AUTOMATIC" }),
		practiceSettings({
			etag: '"2"',
			defaultFeedbackModeOverride: "AUTOMATIC",
			workCopyEnabled: true,
		}),
		practiceSettings({
			etag: '"3"',
			defaultFeedbackMode: "OFF",
			defaultFeedbackModeOverride: "OFF",
			workCopyEnabled: true,
		}),
	];
	const writes: { etag: string | null; body: UpdatePracticeSettingsRequest }[] = [];
	server.use(
		http.get(`${api}/practice-settings`, () => HttpResponse.json(settings)),
		http.patch<never, UpdatePracticeSettingsRequest>(
			`${api}/practice-settings`,
			async ({ request }) => {
				const body = await request.json();
				writes.push({ etag: request.headers.get("If-Match"), body });
				const accepted = updates.shift();
				assert(accepted);
				settings = accepted;
				return HttpResponse.json(settings);
			},
		),
	);
	const user = userEvent.setup();
	renderRouteAt(page);
	await user.click(
		await screen.findByRole("button", { name: "Change the workspace default" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText(/saved Only when asked mode/u);
	await user.click(screen.getByRole("radio", { name: "Automatic" }));
	await user.click(await screen.findByRole("button", { name: "Send automatically" }));
	await screen.findByRole("radio", { name: "Automatic", checked: true });
	await user.click(screen.getByRole("switch", { name: "Post on the work", checked: false }));
	await screen.findByRole("switch", { name: "Post on the work", checked: true });
	await user.click(screen.getByRole("radio", { name: "Off" }));
	await screen.findByRole("radio", { name: "Off", checked: true });
	await waitFor(() => {
		const copy = screen.getByRole("switch", { name: "Post on the work", checked: false });
		expect(copy).toHaveProperty("disabled", true);
	});
	expect(writes).toStrictEqual([
		{ etag: '"0"', body: { defaultFeedbackMode: "AUTOMATIC" } },
		{ etag: '"1"', body: { workCopyEnabled: true } },
		{ etag: '"2"', body: { defaultFeedbackMode: "OFF" } },
	]);
});

it("opens the comments for a delivery problem and can clear that filter", async () => {
	const commentRequests = serveFeedback();
	const user = userEvent.setup();
	renderRouteAt(page);

	await user.click(await screen.findByRole("link", { name: "2 to check" }, ROUTE_RENDER_WAIT));
	await screen.findByRole("radio", { name: "To check (2)", checked: true }, ROUTE_RENDER_WAIT);
	await waitFor(() =>
		expect(commentRequests.at(-1)?.searchParams.get("reason")).toBe("GITHUB/FAILED"),
	);
	await user.click(screen.getByRole("button", { name: "Clear reason" }));
	await waitFor(() => {
		expect(commentRequests.at(-1)?.searchParams.get("failed")).toBe("true");
		expect(commentRequests.at(-1)?.searchParams.has("reason")).toBe(false);
	});
});

it.each([
	["19", ["#mentoring-fault-slack-credential_refused"]],
	["20", []],
])("shows the connection in Delivery problems when it opened on the %s Oct", async (day, marks) => {
	serveFeedback();
	server.use(
		http.get(`${api}/overview`, () =>
			HttpResponse.json({
				checkedAt: "2026-10-20T14:00:00Z",
				integrations: {
					connected: ["SLACK"],
					faults: [
						{
							tool: "SLACK",
							cause: "CREDENTIAL_REFUSED",
							action: "RECONNECT",
							openedAt: `2026-10-${day}T09:30:00Z`,
						},
					],
				},
			}),
		),
	);
	renderRouteAt(page);

	const failures = await screen.findByRole(
		"region",
		{ name: "Delivery problems" },
		ROUTE_RENDER_WAIT,
	);
	const repair = await within(failures).findByRole("link", { name: "Open Slack connection" });
	expect(repair.getAttribute("href")).toBe("/w/acme/admin/integrations/slack");
	const activity = await screen.findByRole(
		"table",
		{ name: "Daily reviews, results and posted comments" },
		ROUTE_RENDER_WAIT,
	);
	expect(
		within(activity)
			.queryAllByRole("link", { name: "Slack refused access" })
			.map((link) => link.getAttribute("href")),
	).toStrictEqual(marks);
});

it("opens the posted comments for the day selected in the activity table", async () => {
	const commentRequests = serveFeedback();
	const user = userEvent.setup();
	renderRouteAt(page);
	const activity = within(
		await screen.findByRole(
			"table",
			{ name: "Daily reviews, results and posted comments" },
			ROUTE_RENDER_WAIT,
		),
	);
	const posted = within(activity.getByRole("row", { name: /^Comments posted/u }));
	const day = posted.getAllByRole("link", { name: "1" })[0];
	assert(day);
	await user.click(day);

	await waitFor(() => {
		const selected = commentRequests.at(-1)?.searchParams;
		expect(selected?.get("postedFrom")).toBe("2026-10-19");
		expect(selected?.get("postedTo")).toBe("2026-10-19");
	});
	await screen.findByText(/Posted 2026-10-19/u);
});

it("keeps the review scope when opening Reviews from feedback history", async () => {
	serveFeedback();
	renderRouteAt(`${page}?groupSlug=["review-ready-work"]&from=2026-10-13&to=2026-10-19&utc=true`);
	const link = await screen.findByRole(
		"link",
		{ name: /^Reviews behind this feedback/u },
		ROUTE_RENDER_WAIT,
	);
	assert(link instanceof HTMLAnchorElement);
	const address = new URL(link.href);
	expect(address.pathname).toBe("/w/acme/admin/practices/reviews");
	expect(address.searchParams.get("groupSlug")).toContain("review-ready-work");
	expect(address.searchParams.get("from")).toBe("2026-10-13");
	expect(address.searchParams.get("to")).toBe("2026-10-19");
	expect(address.searchParams.get("utc")).toBe("true");
});

it("sends old feedback addresses to the missing-page notice", async () => {
	serveFeedback();
	renderRouteAt("/w/acme/admin/practices/reviews/feedback");
	await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
	const home = screen.getByRole("link", { name: "Go to the home page" });
	expect(home.getAttribute("href")).toBe("/");
});

it("marks only Feedback as current among the tabs of Mentoring", async () => {
	serveFeedback();
	renderRouteAt(page);
	const navigation = await screen.findByRole(
		"navigation",
		{ name: "Mentoring" },
		ROUTE_RENDER_WAIT,
	);
	const tabs = within(navigation);
	expect(tabs.getAllByRole("link", { current: "page" })).toStrictEqual([
		tabs.getByRole("link", { name: "Feedback" }),
	]);
});

it.each([
	["design.board", "In the Figma plugin", true],
	["docs.document", /Document reviews send no feedback to authors/u, false],
])(
	"shows the feedback options the connected work kind %s supports",
	async (kind, notice, sendsPrivate) => {
		serveFeedback();
		server.use(
			http.get(`${api}/practices/definition-options`, () =>
				HttpResponse.json({
					itemTypes: [{ kind, feedbackOnWork: false, events: [{ connected: true }] }],
				}),
			),
		);
		renderRouteAt(page);
		await screen.findByText(notice, undefined, ROUTE_RENDER_WAIT);
		await screen.findByRole("table", { name: "Daily reviews and results" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("heading", { name: "Comments on the work" })).toBeNull();
		expect(screen.queryByRole("heading", { name: /^Delivery breakdown/u })).toBeNull();
		expect(screen.queryByRole("heading", { name: /^Private feedback delivery/u }) !== null).toBe(
			sendsPrivate,
		);
	},
);
