import { screen, waitFor } from "@testing-library/react";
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
		current: {
			from: "2026-10-13T00:00:00Z",
			to: "2026-10-20T00:00:00Z",
			stages: [{ stage: "SENT", pieces: 5 }, { stage: "WITHHELD" }],
			withholdingReasons: [],
		},
		previous: {
			from: "2026-10-06T00:00:00Z",
			to: "2026-10-13T00:00:00Z",
			stages: [{ stage: "SENT", pieces: 10 }, { stage: "WITHHELD" }],
			withholdingReasons: [],
		},
		openFailures: [
			{
				count: 2,
				description: "Comment delivery failed",
				reason: "DELIVERY_FAILED",
				oldestFailure: "2026-10-10T00:00:00Z",
			},
		],
	};
	const commentFilters: (string | null)[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(api, () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		...new ConversationFake("acme").handlers(),
		http.get(`${api}/practice-settings`, () => HttpResponse.json(practiceSettings())),
		http.get(`${api}/feedback-settings`, () =>
			HttpResponse.json({ etag: '"3"', deliveryStatus: "ACTIVE" }),
		),
		http.get(`${api}/practices`, () => HttpResponse.json([])),
		http.get(`${api}/practices/reviews/feedback/delivery-summary`, () =>
			HttpResponse.json(summary),
		),
		http.get(`${api}/practices/reviews/feedback/comments`, ({ request }) => {
			commentFilters.push(new URL(request.url).searchParams.get("failed"));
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
	return commentFilters;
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
	await screen.findByRole("table", { name: "Private feedback across two complete weeks" });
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
	await screen.findByText(/^Only when asked is saved/u);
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

it("opens failed comments from an earlier delivery link", async () => {
	const commentFilters = serveFeedback();
	renderRouteAt('/w/acme/admin/practices/reviews/feedback?state=["FAILED"]');

	await screen.findByRole("radio", { name: "Failed (2)", checked: true }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(commentFilters).toContain("true"));
});
