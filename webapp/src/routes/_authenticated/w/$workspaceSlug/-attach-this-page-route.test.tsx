import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";

import type {
	EvidenceCitation,
	ProfileReview,
	ResultDetail,
	ReviewedPractice,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import type { ATTACHABLE_PAGES } from "@/lib/page-tools/attachable-pages";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { detailResult, detailReview } from "@/stories/practice-detail-story-mock-data";
import { groups, practiceStandings } from "@/stories/practice-profile-story-mock-data";
import { openProfileReviewDetail, profileReviews } from "@/stories/profile-reviews-story-mock-data";
import { expectWholePage, readRoute, type SweptRoute } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

// The production `allow`, which the sweep also reads to count the places that `query` opened.
vi.mock("@/lib/page-tools/allow", async (original) => {
	const { sweptAllow } = await import("@/test/confirm-sweep");
	return sweptAllow(original);
});

const [practice] = practiceStandings;
const [ownResult] = detailReview.results;
if (practice === undefined || ownResult === undefined) {
	throw new Error("The fixtures carry a practice with a standing and a review with a result");
}

/** The reader's review of the work, as the practice's level lists it. */
const practiceReview: ProfileReview = {
	...detailReview,
	results: [{ ...ownResult, practiceSlug: practice.slug, practiceName: practice.name }],
};

const reviewedPractices: ReviewedPractice[] = practiceStandings.map((standing) => ({
	slug: standing.slug,
	name: standing.name,
	group: groups.find((candidate) => candidate.slug === standing.groupSlug) ?? null,
	whyItMatters: null,
	whatGoodLooksLike: null,
}));

/** Each attachable page, as the composer test opens it (ADR 0170 decision 6). */
const ATTACHABLE_ROUTES = {
	"/_authenticated/w/$workspaceSlug/practice-profile": {
		url: "/w/acme/practice-profile",
		heading: "Practice profile",
	},
	"/_authenticated/w/$workspaceSlug/feedback/$itemId": {
		url: "/w/acme/feedback/101",
		heading: "Your feedback on this work",
	},
} satisfies Record<keyof typeof ATTACHABLE_PAGES, SweptRoute>;

/**
 * Each attachable page with the most on it that another person can be in. The practice profile opens
 * an observation, whose evidence quotes the work and the comments on it.
 */
const SWEPT_ROUTES = {
	"/_authenticated/w/$workspaceSlug/practice-profile": {
		url: `/w/acme/practice-profile?detail=${encodeURIComponent(
			JSON.stringify([`practice:${practice.slug}`]),
		)}&practiceTab=results&observation=${ownResult.id}`,
		heading: "Practice profile",
		prepare: showTheObservation,
	},
	"/_authenticated/w/$workspaceSlug/feedback/$itemId": {
		...ATTACHABLE_ROUTES["/_authenticated/w/$workspaceSlug/feedback/$itemId"],
		prepare: openEveryResult,
	},
} satisfies Record<keyof typeof ATTACHABLE_PAGES, SweptRoute & { prepare: () => Promise<void> }>;

/** Another person in the workspace: a reviewer whose comment on the reader's work is quoted. */
const OTHER_PERSON = {
	comment: "Quillon Marbleworth: zebra-lantern-7Q4, please keep this between us",
	/** A token that the reader's diff committed, which a quote can show. */
	secret: "hph_fixture_secret_5c1e9d0a",
};

/** What the sweep looks for: text that only the seeded comment and the secret hold. */
const SEEDED = ["zebra-lantern-7Q4", OTHER_PERSON.secret];

function quoted(citation: Partial<EvidenceCitation>): EvidenceCitation {
	return {
		commit: null,
		endLine: 1,
		path: null,
		quote: null,
		side: null,
		sourceKind: "scm.pull-request.comments",
		sourcePath: null,
		startLine: 1,
		verification: null,
		...citation,
	};
}

/** Every result's evidence quotes the other person's comment, and a problem quotes the secret. */
function resultWithOtherPerson(id: string): ResultDetail {
	const [first, ...rest] = detailResult.problems;
	return {
		...detailResult,
		id,
		problems:
			first === undefined
				? []
				: [
						{
							...first,
							citations: [
								...first.citations,
								quoted({
									sourceKind: "scm.pull-request.diff",
									path: "src/config.ts",
									side: "NEW",
									quote: `const token = "${OTHER_PERSON.secret}";`,
								}),
							],
						},
						...rest,
					],
		evidence: {
			citations: [
				...(detailResult.evidence?.citations ?? []),
				quoted({ quote: OTHER_PERSON.comment }),
			],
			openQuestions: [],
			search: null,
			inapplicability: null,
		},
	};
}

/** Hephaestus answers this member: they chose in-house models, and one is ready. */
const ANSWERS: WorkspaceOnboarding = {
	...workspaceOnboarding(),
	aiChoice: "IN_HOUSE_ONLY",
	aiOptions: [
		{ choice: "IN_HOUSE_ONLY", conversationReady: true, practiceReviewsReady: true, models: [] },
	],
};

function serve({ pageTools = true }: { pageTools?: boolean } = {}) {
	const conversation = new ConversationFake("acme");
	// The first handler that matches answers, so these go before the populated reads.
	server.use(
		http.get("*/user/features", () =>
			HttpResponse.json(mockFeatureFlags({ PAGE_TOOLS: pageTools })),
		),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () => HttpResponse.json(ANSWERS)),
		http.get("*/workspaces/:workspaceSlug/practices/results/:resultId", ({ params }) =>
			HttpResponse.json(resultWithOtherPerson(String(params.resultId))),
		),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviewed", () =>
			HttpResponse.json(reviewedPractices),
		),
		http.get("*/workspaces/:workspaceSlug/practice-groups/:groupSlug/reviews", () =>
			HttpResponse.json({
				content: [practiceReview],
				page: 0,
				size: 10,
				totalElements: 1,
				totalPages: 1,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", ({ params }) =>
			HttpResponse.json({ practiceSlug: String(params.practiceSlug), visual: null, guide: null }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-profile/reviews/:reviewId", () =>
			HttpResponse.json(openProfileReviewDetail),
		),
		http.get("*/workspaces/:workspaceSlug/practice-profile/reviews", () =>
			HttpResponse.json({
				content: profileReviews,
				page: 0,
				size: 10,
				totalElements: profileReviews.length,
				totalPages: 1,
			}),
		),
		...conversation.handlers(),
		...accountHandlers,
		...workspaceHandlers(),
	);
	return conversation;
}

/**
 * The person opens every closed result of the work. Where the page shows evidence, the seeded comment
 * and secret are then on it, so the sweep cannot pass on a page that never showed them.
 */
async function openEveryResult() {
	await waitFor(() => {
		expect(
			document.querySelectorAll('main [data-slot="collapsible-trigger"]').length,
		).toBeGreaterThan(0);
	}, ROUTE_RENDER_WAIT);
	for (const trigger of document.querySelectorAll<HTMLElement>(
		'main [data-slot="collapsible-trigger"][aria-expanded="false"]',
	)) {
		fireEvent.click(trigger);
	}
}

/** The open observation shows its evidence, with the seeded comment and secret. */
async function showTheObservation() {
	await screen.findAllByText(OTHER_PERSON.comment, { exact: false }, ROUTE_RENDER_WAIT);
	await screen.findAllByText(OTHER_PERSON.secret, { exact: false }, ROUTE_RENDER_WAIT);
}

beforeAll(async () => {
	await loadRouteCode(...Object.values(SWEPT_ROUTES).map(({ url }) => url), "/w/acme/activity");
}, ROUTE_RENDER_WAIT.timeout);

describe("the other-person sweep over every attachable page", () => {
	it.each(Object.entries(SWEPT_ROUTES))(
		"%s gives the page tools no other person's text and no secret",
		async (_, route) => {
			serve();
			const read = await readRoute(route, route.prepare);

			for (const text of SEEDED) {
				expect(
					read.text,
					"Put data-agent-hidden on content that another person wrote or that is about another person, and data-agent-secret on a secret (ADR 0170 decision 4).",
				).not.toContain(text);
			}
			expectWholePage(read);
		},
	);
});

async function openPanel() {
	const user = userEvent.setup();
	// The header's button, which carries the mark that leaves opening it to the person.
	await waitFor(() =>
		expect(
			screen
				.queryAllByRole("button", { name: /^Ask Hephaestus/u })
				.some((button) => button.dataset.agentConfirm !== undefined),
		).toBe(true),
	);
	const trigger = screen
		.getAllByRole("button", { name: /^Ask Hephaestus/u })
		.find((button) => button.dataset.agentConfirm !== undefined);
	if (trigger === undefined) {
		throw new Error("No Ask Hephaestus button in the header");
	}
	await user.click(trigger);
	const panel = await screen.findByRole("dialog", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
	await within(panel).findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);
	return { user, panel };
}

describe("Attach this page", () => {
	it.each(Object.values(ATTACHABLE_ROUTES))(
		"is in the composer on $url",
		async ({ url, heading }) => {
			serve();
			renderRouteAt(url);
			await screen.findByRole("heading", { level: 1, name: heading }, ROUTE_RENDER_WAIT);
			const { panel } = await openPanel();

			// The toggle's code loads with the first page that offers it.
			await expect(
				within(panel).findByRole("button", { name: "Attach this page" }),
			).resolves.toHaveProperty("ariaPressed", "false");
		},
	);

	it("is not offered on a page that ATTACHABLE_PAGES does not declare", async () => {
		serve();
		renderRouteAt("/w/acme/activity");
		await screen.findByRole("heading", { level: 1, name: "Activity" }, ROUTE_RENDER_WAIT);
		const { user, panel } = await openPanel();
		// The toggle's code loads lazily, so a question round trip comes first: a toggle that rendered
		// by mistake has loaded by then.
		await user.type(
			within(panel).getByRole("textbox", { name: "Message Hephaestus" }),
			"Why is this Not met?{Enter}",
		);
		await within(panel).findByText("Why is this Not met?", undefined, ROUTE_RENDER_WAIT);

		expect(within(panel).queryByRole("button", { name: "Attach this page" })).toBeNull();
	});

	it.each(Object.values(ATTACHABLE_ROUTES))(
		"stays dark with PAGE_TOOLS off on $url: no Attach this page, no proposal, no mark",
		async ({ url, heading }) => {
			const conversation = serve({ pageTools: false });
			renderRouteAt(url);
			await screen.findByRole("heading", { level: 1, name: heading }, ROUTE_RENDER_WAIT);
			const { user, panel } = await openPanel();

			await user.type(
				within(panel).getByRole("textbox", { name: "Message Hephaestus" }),
				"Why is this Not met?{Enter}",
			);
			await waitFor(() => expect(conversation.submissions).toHaveLength(1));
			await within(panel).findByText("Why is this Not met?", undefined, ROUTE_RENDER_WAIT);

			// After the round trip, so a toggle that rendered by mistake has loaded its code.
			expect(within(panel).queryByRole("button", { name: "Attach this page" })).toBeNull();
			expect(screen.queryByText(/^Sent with the page/u)).toBeNull();
			expect(screen.queryByRole("region", { name: "Page proposal" })).toBeNull();
			expect(screen.queryByText(/^(?:Reading|Read|Could not read) this page/u)).toBeNull();
		},
	);

	it("marks the question that carried the page, sends nothing new, and is off for the next one", async () => {
		const conversation = serve();
		renderRouteAt("/w/acme/feedback/101");
		await screen.findByRole(
			"heading",
			{ level: 1, name: "Your feedback on this work" },
			ROUTE_RENDER_WAIT,
		);
		const { user, panel } = await openPanel();

		const attach = await within(panel).findByRole("button", { name: "Attach this page" });
		await user.click(attach);
		expect(attach).toHaveProperty("ariaPressed", "true");
		await user.type(
			within(panel).getByRole("textbox", { name: "Message Hephaestus" }),
			"Why is this Not met?{Enter}",
		);

		await within(panel).findByText("Sent with the page", { exact: false }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(conversation.submissions).toHaveLength(1));
		// The page name, as every question from the panel carries it, and nothing else.
		expect(conversation.submissions.map((request) => Object.keys(request))).toStrictEqual([
			["requestId", "text", "pageContext"],
		]);
		expect(conversation.submissions[0]).toMatchObject({
			text: "Why is this Not met?",
			pageContext: "Your feedback on this work",
		});
		expect(within(panel).getByRole("button", { name: "Attach this page" })).toHaveProperty(
			"ariaPressed",
			"false",
		);
	});
});
