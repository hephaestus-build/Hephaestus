/**
 * Get started and the example of feedback in the built app, against the synthetic workspace of the
 * user-guide screenshots: a member whose first review still waits for their own work. It proves the
 * routed path at 320 px (from the navigation to the steps, focus, Back to the opener, the boundary
 * between the example and the member's real state) and the card in the sidebar of a wide window.
 * Every state it reaches is attached as a screenshot.
 */
import type { BrowserContext, Page } from "@playwright/test";

import { getResponse, http, HttpResponse, type RequestHandler } from "msw";

import { accountRow, expect, test } from "./fixtures.ts";
import { API, APP } from "./journey-cost.ts";
import { useFixtureApi } from "./screenshots/fixture-api.ts";
import { settled } from "./screenshots/settled.ts";
import { NOW, story, WORKSPACE } from "./screenshots/story.ts";
import { handlers, onboarding, sourceHandlers } from "./screenshots/workspace.ts";

const GET_STARTED_PAGE = `/w/${WORKSPACE}/onboarding`;
const PROFILE = `/w/${WORKSPACE}/practices?view=yours`;

/**
 * The member before their first review: no review recorded, nothing that blocks one, and so no
 * standing and no feedback yet.
 */
const dayOne = [
	http.put(`*/workspaces/${WORKSPACE}/onboarding/me/get-started`, () =>
		HttpResponse.json({ ...onboarding, getStartedHidden: true }),
	),
	http.get(`*/workspaces/${WORKSPACE}/onboarding/me`, () =>
		HttpResponse.json({ ...onboarding, getStartedHidden: false }),
	),
	http.get(`*/workspaces/${WORKSPACE}/practice-profile/overview`, () =>
		HttpResponse.json({
			latestReview: null,
			activeReview: null,
			finishedWithoutObservations: null,
			reviewReadiness: {
				blocker: null,
				events: ["scm.pull_request.opened"],
			},
			reviewedItems: [],
			changes: [],
			window: { since: NOW.toISOString(), until: NOW.toISOString() },
		}),
	),
	http.get(`*/workspaces/${WORKSPACE}/practices/standings`, () => HttpResponse.json([])),
	http.get(`*/workspaces/${WORKSPACE}/practice-groups/standings`, () => HttpResponse.json([])),
	http.get(`*/workspaces/${WORKSPACE}/practices/reviewed`, () => HttpResponse.json([])),
	http.get(`*/workspaces/${WORKSPACE}/practices/feedback/practice-page`, () =>
		HttpResponse.json([]),
	),
];

/** Answers the API from the synthetic workspace and records every request the page makes. */
async function member(
	context: BrowserContext,
	overrides: RequestHandler[] = dayOne,
): Promise<string[]> {
	const requests: string[] = [];
	await context.route(
		(url) => url.origin !== APP,
		async (route) => route.abort(),
	);
	await useFixtureApi(context, APP, API);
	await context.route(`${API}/**`, async (route) => {
		const request = route.request();
		requests.push(`${request.method()} ${new URL(request.url()).pathname}`);
		const response = await getResponse(
			[...overrides, ...handlers("MEMBER")],
			new Request(request.url(), { method: request.method(), headers: request.headers() }),
		);
		if (response === undefined) {
			return route.fulfill({ status: 404 });
		}
		return route.fulfill({
			status: response.status,
			headers: Object.fromEntries(response.headers),
			body: Buffer.from(await response.arrayBuffer()),
		});
	});
	return requests;
}

async function shot(page: Page, name: string) {
	await test.info().attach(name, { body: await page.screenshot(), contentType: "image/png" });
}

test.afterEach(async ({ context }) => context.unrouteAll({ behavior: "ignoreErrors" }));

test("at 320 px Get started is in the navigation, and the example keeps to its own page", async ({
	page,
	context,
}) => {
	await page.setViewportSize({ width: 320, height: 640 });
	const requests = await member(context);
	await page.clock.setFixedTime(NOW);

	await page.goto(PROFILE);
	const menu = page.getByRole("button", { name: /Toggle sidebar$/u });
	await expect(menu).toBeVisible();
	// Nothing about it stands on the page itself.
	await expect(page.getByRole("link", { name: "Get started" })).toHaveCount(0);
	await menu.focus();
	await page.keyboard.press("Enter");
	const navigation = page.getByRole("dialog", { name: "Navigation" });
	const entry = navigation.getByRole("link", { name: "Get started" });
	await expect(entry).toBeVisible();
	await expect(navigation.getByRole("progressbar", { name: "Steps done" })).toHaveAttribute(
		"aria-valuetext",
		"1 of 2",
	);
	await shot(page, "320-navigation");

	// The member's own page read its feed; from here on, nothing may.
	const before = requests.length;
	await entry.focus();
	await page.keyboard.press("Enter");
	await expect(page).toHaveURL(new RegExp(`${GET_STARTED_PAGE}#get-started$`, "u"));
	const section = page.getByRole("region", { name: "Get started" });
	// The address named the section: it comes into view with focus on its heading.
	const sectionHeading = section.getByRole("heading", { level: 2, name: "Get started" });
	await expect(sectionHeading).toBeFocused();
	await expect(sectionHeading).toBeInViewport();
	await expect(page.getByText("Current choice: In-house", { exact: true })).toBeVisible();
	await shot(page, "320-get-started-page");

	const example = section.getByRole("link", { name: "Follow an example of feedback" });
	await example.focus();
	await page.keyboard.press("Enter");
	await expect(page).toHaveURL(new RegExp(`/w/${WORKSPACE}/example`, "u"));
	const label = page.getByRole("region", { name: "This is an example, not your work" });
	await expect(label).toBeVisible();
	await test.info().attach("320-example-aria", {
		body: await page.locator("main").ariaSnapshot(),
		contentType: "text/plain",
	});
	await shot(page, "320-example-card");

	await page.getByRole("link", { name: /^Next: What the review found/u }).focus();
	await page.keyboard.press("Enter");
	const found = page.getByRole("heading", { level: 2, name: /^What the review found on #34/u });
	await expect(found).toBeFocused();
	await expect(label).toBeVisible();
	await shot(page, "320-example-evidence");

	// Back steps through the example, then out of it to the page that opened it.
	await page.goBack();
	await expect(page.getByRole("heading", { level: 2, name: "The feedback card" })).toBeVisible();
	await page.goBack();
	await expect(page).toHaveURL(new RegExp(GET_STARTED_PAGE, "u"));
	await expect(page.getByRole("region", { name: "Get started" })).toBeVisible();
	await shot(page, "320-back-at-opener");

	const after = requests.slice(before);
	expect(after.filter((request) => request.includes("/practices/feedback"))).toEqual([]);
	expect(after.filter((request) => !request.startsWith("GET "))).toEqual([]);
});

test("on a wide window the sidebar has Get started, and Help keeps it after Hide", async ({
	page,
	context,
}) => {
	await page.setViewportSize({ width: 1280, height: 800 });
	await member(context);
	await page.clock.setFixedTime(NOW);

	await page.goto(PROFILE);
	const card = page.getByRole("link", { name: "Get started" });
	await expect(card).toBeInViewport({ ratio: 1 });
	await shot(page, "wide-sidebar-top");
	await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
	await expect(card).toBeInViewport({ ratio: 1 });
	await shot(page, "wide-sidebar-end");

	await page.getByRole("button", { name: "Hide Get started" }).click();
	await expect(card).toHaveCount(0);
	await accountRow(page, story.people.alex.name).click();
	await page.getByRole("menuitem", { name: "Help" }).click();
	await page.getByRole("menuitem", { name: "Get started 1 of 2" }).click();
	await expect(page.getByRole("heading", { level: 2, name: "Get started" })).toBeFocused();
});

for (const display of ["light", "dark", "phone"] as const) {
	test.describe(`work references in the ${display} view`, () => {
		test.use({
			viewport: display === "phone" ? { width: 390, height: 844 } : { width: 1120, height: 900 },
			colorScheme: display === "dark" ? "dark" : "light",
			reducedMotion: "reduce",
		});

		test("the example follows a GitLab workspace", async ({ page, context }) => {
			await member(context, [...sourceHandlers("gitlab"), ...dayOne]);
			await page.clock.setFixedTime(NOW);
			await page.goto(`/w/${WORKSPACE}/example`);
			await expect(
				page.getByRole("region", { name: "This is an example, not your work" }),
			).toContainText("GitLab");
			await expect(page.getByText(/!28 fixed.*!34 fixed/u)).toBeVisible();
			await expect(page.getByText("Recurring in two merge requests")).toBeVisible();
			await settled(page);
			await shot(page, `gitlab-card-${display}`);
			await page.getByRole("link", { name: /^Next: What the review found/u }).click();
			await expect(
				page.getByRole("heading", { name: "What the review found on !34" }),
			).toBeVisible();
			await expect(page.getByRole("main")).not.toContainText(/pull request|#34/u);
			await settled(page);
			await shot(page, `gitlab-evidence-${display}`);
		});

		test("one feedback list distinguishes GitHub and GitLab changes with the same number", async ({
			page,
			context,
		}) => {
			await member(context, sourceHandlers("mixed"));
			await page.clock.setFixedTime(NOW);
			await page.goto(PROFILE);
			await settled(page);
			for (const [label, url] of [
				[
					"Recurring in one pull request on GitHub",
					"https://github.com/orbit-labs/dashboard/pull/219",
				],
				[
					"Recurring in one merge request on GitLab",
					"https://gitlab.example.com/orbit-labs/dashboard/-/merge_requests/219",
				],
			] as const) {
				const trigger = page.getByRole("button", { name: label });
				await trigger.click();
				const panel = page.getByRole("dialog", { name: label, exact: true });
				await expect(panel.getByRole("link")).toHaveAttribute("href", url);
				await page.keyboard.press("Escape");
				await expect(trigger).toBeFocused();
			}
			await settled(page);
			await shot(page, `mixed-${display}`);
		});
	});
}
