import { screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import type {
	EvidenceCitation,
	ProfileReview,
	ResultDetail,
	ReviewedPractice,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { detailResult, detailReview } from "@/stories/practice-detail-story-mock-data";
import { groups, practiceStandings } from "@/stories/practice-profile-story-mock-data";
import { openProfileReviewDetail, profileReviews } from "@/stories/profile-reviews-story-mock-data";
import { expectWholePage, readRoute } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT } from "@/test/router-harness";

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

/** The practice profile with an observation open, whose evidence quotes the work and the comments on it. */
const SWEPT_ROUTE = {
	url: `/w/acme/practices?view=yours&detail=${encodeURIComponent(
		JSON.stringify([`practice:${practice.slug}`]),
	)}&practiceTab=results&observation=${ownResult.id}`,
	heading: "Practices",
};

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
		hidden: null,
		sourcePath: null,
		startLine: 1,
		piece: null,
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
									hidden: null,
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

function serve() {
	const conversation = new ConversationFake("acme");
	// The first handler that matches answers, so these go before the populated reads.
	server.use(
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () => HttpResponse.json(ANSWERS)),
		http.get(
			"*/workspaces/:workspaceSlug/practices/results/:resultId/evidence/:piece",
			({ params, request }) => {
				const result = resultWithOtherPerson(String(params.resultId));
				const query = new URL(request.url).searchParams;
				const citations = new Map([
					[
						"PROBLEM",
						result.problems.find((problem) => problem.id === query.get("problemId"))?.citations,
					],
					["CITATION", result.evidence?.citations],
				]).get(String(params.piece));
				const quote = citations?.[Number(query.get("index"))]?.quote;
				return HttpResponse.json(
					quote == null ? { kind: "UNAVAILABLE" } : { kind: "QUOTE", quote, omissions: [] },
				);
			},
		),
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
}

/** The open observation shows its evidence, with the seeded comment and secret. */
async function showTheObservation() {
	await screen.findAllByText(OTHER_PERSON.comment, { exact: false }, ROUTE_RENDER_WAIT);
	await screen.findAllByText(OTHER_PERSON.secret, { exact: false }, ROUTE_RENDER_WAIT);
}

beforeAll(async () => loadRouteCode(SWEPT_ROUTE.url), ROUTE_RENDER_WAIT.timeout);

it("gives the page tools no other person's text and no secret on the practice profile", async ({
	signal,
}) => {
	serve();
	const read = await readRoute(SWEPT_ROUTE, signal, showTheObservation);

	for (const text of SEEDED) {
		expect(
			read.text,
			"Put data-agent-hidden on content that another person wrote or that is about another person, and data-agent-secret on a secret (ADR 0170 decision 4).",
		).not.toContain(text);
	}
	expectWholePage(read);
});
