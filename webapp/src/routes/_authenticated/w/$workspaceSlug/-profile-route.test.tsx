import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";

import type { PracticePageFeedback, QuestionCheck, ReviewQuestion } from "@/api/types.gen";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { reviewItem } from "@/mocks/fixtures/review-items";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { serveLearning } from "@/modules/learning/entry/learning-server-fixture";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";
import { toWire } from "@/test/to-wire";

const PAGE = "/w/acme/profile";
const API = "*/workspaces/acme/reviews";
const CARDS = "*/workspaces/acme/practices/feedback/practice-page";
const COMPETENCY = "testing-discipline";
const PRACTICE = "ships-tests-with-the-change";

const counts = { met: 1, partlyMet: 0, notMet: 3, inconclusive: 0, notApplicable: 0 };
const question: ReviewQuestion = {
	id: 7,
	question: "Does a test fail without the change?",
	asked: true,
	status: "NEEDS_ATTENTION",
	outcomes: [COMPETENCY, "choose-the-cases-that-would-find-a-mistake"],
	basedOn: [PRACTICE],
	relevantTo: [],
	work: counts,
};
const answer: QuestionCheck = {
	id: "check-1",
	reviewId: "review-1",
	work: reviewItem,
	question: question.question,
	status: "ANSWERED",
	answer: "No",
	occurredAt: new Date("2026-12-30T10:00:00Z"),
	reviewedAt: new Date("2026-12-30T10:00:00Z"),
};
const card: PracticePageFeedback = {
	kind: "FEEDBACK",
	id: "00000000-0000-4000-8000-000000000201",
	headline: "Three fixes came without a test",
	body: "A reviewer cannot see that the fault is gone.",
	nextStep: null,
	practiceSlug: PRACTICE,
	name: "Include tests with the change",
	groupSlug: null,
	groupName: null,
	preparedAt: new Date("2026-12-30T10:00:00Z"),
	readAt: null,
	closedAt: null,
	closedBy: null,
	response: null,
	withdrawn: false,
	cleanNeeded: 3,
	cleanWork: [],
	evidence: [],
	copy: null,
};
const noRows = { content: [] };
const readCards = vi.fn(() => HttpResponse.json([toWire(card)]));

const servePractices = (practicesEnabled: boolean) =>
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled })]),
		),
	);

beforeAll(async () => loadRouteCode(PAGE), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	readCards.mockClear();
	serveLearning();
	servePractices(true);
	server.use(
		http.get(CARDS, readCards),
		http.get(`${API}/readiness`, () =>
			HttpResponse.json({ blocker: null, events: ["pull_request.opened"] }),
		),
		http.get(`${API}/questions`, () =>
			HttpResponse.json({
				questions: [question],
				entries: [{ key: COMPETENCY, findings: 0 }],
				otherFindings: 2,
			}),
		),
		http.get(`${API}/questions/7/checks`, () => HttpResponse.json({ content: [toWire(answer)] })),
		http.get(`${API}/findings`, () => HttpResponse.json(noRows)),
	);
});

async function open(path = PAGE) {
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { level: 1, name: "Profile" }, ROUTE_RENDER_WAIT);
	return { user, levels: () => stackInSearch(router.state.location.search.detail) };
}

const level = async (name: string) =>
	within(await screen.findByRole("dialog", { name }, ROUTE_RENDER_WAIT));

it("leads from a competency to the answers behind a question, and to what the person can try", async () => {
	const { user, levels } = await open();
	await user.click(
		await screen.findByRole("link", { name: /^Testing your changes/u }, ROUTE_RENDER_WAIT),
	);
	expect(levels()).toStrictEqual([`learning:${COMPETENCY}`]);

	const competency = await level("Testing your changes");
	await user.click(
		await competency.findByRole("button", { name: new RegExp(question.question, "u") }),
	);
	const answers = within(
		await competency.findByRole("list", { name: new RegExp(question.question, "u") }),
	);
	expect(answers.getByRole("link", { name: /^Open review/u }).getAttribute("href")).toBe(
		"/w/acme/reviews/review-1",
	);
	await user.click(competency.getByRole("link", { name: /^List five inputs/u }));
	expect(levels()).toStrictEqual([
		`learning:${COMPETENCY}`,
		"learning:list-five-inputs-before-you-test",
	]);
	await level("List five inputs before you write a test");
});

it("opens the practice of a feedback card as an entry of Learning", async () => {
	const { user, levels } = await open();
	const article = within(await screen.findByRole("article", {}, ROUTE_RENDER_WAIT));
	await user.click(article.getByRole("button", { name: /Include tests with the change/u }));
	expect(levels()).toStrictEqual([`learning:${PRACTICE}`]);
	// The question rests on this practice, so its level shows the same answer as the competency.
	const practice = await level("Include tests with the change");
	await practice.findByText(question.question);
});

it("keeps Findings without a competency in reach, also when every question has one", async () => {
	const asked = vi.fn();
	server.use(
		http.get(`${API}/findings`, ({ request }) => {
			asked(new URL(request.url).search);
			return HttpResponse.json(noRows);
		}),
	);
	const { user, levels } = await open();
	await user.click(
		await screen.findByRole("link", { name: /^Other questions/u }, ROUTE_RENDER_WAIT),
	);
	expect(levels()).toStrictEqual(["questions:other"]);
	const other = await level("Other questions");
	await other.findByText("Findings (2)");
	await waitFor(() => expect(asked).toHaveBeenCalledWith("?work=MINE&days=90&size=20"));
});

it("says that reviews are off and does not mark the cards as seen", async () => {
	servePractices(false);
	server.use(
		http.get(`${API}/readiness`, () => HttpResponse.json({ blocker: "REVIEWS_OFF", events: [] })),
	);
	await open();
	await screen.findByText("Practice reviews are off here");
	await screen.findByRole("heading", { name: "In focus" });
	expect(readCards).not.toHaveBeenCalled();
});

it("shows the goals and the cards when the read of the questions fails", async () => {
	server.use(
		http.get(`${API}/questions`, () =>
			HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
		),
	);
	await open();
	await screen.findByRole("article", {}, ROUTE_RENDER_WAIT);
	await screen.findByText(/^You do not have access/u);
	expect(screen.queryByText("No review of your work yet")).toBeNull();
});
