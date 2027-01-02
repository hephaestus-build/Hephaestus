import type { ItemRef, OwnItemReview } from "~/api/types.gen";
import type { ReadyContext, CheckPage, CheckRow, WorkFeedback } from "~/shared/review-context";
import { minutesBefore } from "~/stories/story-clock";
import { codeReference } from "~/testing/references";

export const WEB_APP = "https://hephaestus.example.test";

export const GITLAB_ITEM = {
	id: "4009",
	kind: "gitlab.merge_request",
	parentId: "4001",
	reference: codeReference({
		id: "mr-42",
		kind: "gitlab.merge_request",
		provider: "GITLAB",
		host: "gitlab.fixture.invalid",
		nativeLabel: "!1",
		title: "Add the login screen",
		path: "course.fixture.invalid/workshop/demo",
		url: "https://gitlab.fixture.invalid/course.fixture.invalid/workshop/demo/-/merge_requests/1",
	}),
} satisfies ItemRef;

export const OWN_TRACE: OwnItemReview = {
	item: GITLAB_ITEM,
	review: {
		id: "0b7c1a52-0d3e-4c55-8a0b-1d2e3f4a5b6c",
		kind: "ITEM",
		item: GITLAB_ITEM,
		itemVersion: "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39",
		origin: "EVENT",
		status: "COMPLETE",
		createdAt: minutesBefore(50),
		completedAt: minutesBefore(42),
	},
	events: [
		{
			name: "ready_for_review",
			displayName: "Marked ready for review",
			occurredAt: minutesBefore(50),
		},
	],
};

export const READY: ReadyContext = {
	status: "ready",
	instanceHost: "hephaestus.example.test",
	workspace: { slug: "intro-course", displayName: "Intro Course 2026" },
	alternatives: [],
	unavailable: [],
	item: GITLAB_ITEM,
	requestAllowed: true,
	canInspectReviewDetails: false,
	trace: OWN_TRACE,
	links: { trace: `${WEB_APP}/w/intro-course/feedback/4009` },
	pageUrl: "https://gitlab.fixture.invalid/course.fixture.invalid/workshop/demo/-/merge_requests/1",
	view: "overview",
	fetchedAt: minutesBefore(1),
};

export const READY_ADMIN: ReadyContext = {
	...READY,
	canInspectReviewDetails: true,
	links: {
		...READY.links,
		reviewDetails: `${WEB_APP}/w/intro-course/admin/practices/reviews/?itemId=4009&detail=item%3A4009`,
	},
};

const GITHUB_ITEM = {
	...GITLAB_ITEM,
	kind: "github.pull_request",
	reference: codeReference({
		id: "pr-42",
		kind: "github.pull_request",
		provider: "GITHUB",
		host: "github.com",
		nativeLabel: "#1",
		title: "Add admin API",
		path: "HephaestusTest/lifecycle-validation",
		url: "https://github.com/HephaestusTest/lifecycle-validation/pull/1",
	}),
} satisfies ItemRef;

export const GITHUB_TRACE: OwnItemReview = {
	...OWN_TRACE,
	events: OWN_TRACE.events.map((event) => ({ ...event, name: "ready_for_review" })),
	item: GITHUB_ITEM,
	review: { ...OWN_TRACE.review, item: GITHUB_ITEM },
};

export const READY_ON_GITHUB: ReadyContext = {
	...READY,
	item: GITHUB_ITEM,
	trace: GITHUB_TRACE,
	pageUrl: "https://github.com/HephaestusTest/lifecycle-validation/pull/1",
};

export const NOT_MET_ROW: CheckRow = {
	id: "1a2b3c4d-0000-4000-8000-000000000001",
	question: "Does the description explain why the login screen changed?",
	status: "ANSWERED",
	interpretation: "NOT_MET",
	answer: "No reason given",
};
export const MET_ROW: CheckRow = {
	id: "1a2b3c4d-0000-4000-8000-000000000002",
	question: "Does the title name the screen?",
	status: "ANSWERED",
	interpretation: "MET",
	answer: "Met",
};
export const MEASUREMENT_ROW: CheckRow = {
	id: "1a2b3c4d-0000-4000-8000-000000000003",
	question: "How many changed files have tests?",
	status: "ANSWERED",
	value: 0,
	total: 3,
	unit: "files",
};
export const INCONCLUSIVE_ROW: CheckRow = {
	id: "1a2b3c4d-0000-4000-8000-000000000004",
	question: "Does the test reproduce the login failure?",
	status: "INCONCLUSIVE",
	inconclusiveReason: "NOT_ENOUGH_EVIDENCE",
};
export const OWN_PAGE: CheckPage = {
	rows: [
		NOT_MET_ROW,
		INCONCLUSIVE_ROW,
		MET_ROW,
		MEASUREMENT_ROW,
		{
			id: "1a2b3c4d-0000-4000-8000-000000000005",
			question: "Does the description explain the change to the API?",
			status: "NOT_APPLICABLE",
		},
	],
	hasMore: false,
	fetchedAt: minutesBefore(1),
};
export const LONG_PAGE: CheckPage = {
	rows: Array.from({ length: 25 }, (_, index) => ({
		...(index < 3 ? NOT_MET_ROW : MET_ROW),
		id: String(index),
		question: `Does the description explain how to test the change to screen ${
			index + 1
		} on a narrow window?`,
	})),
	hasMore: true,
	fetchedAt: minutesBefore(1),
};

const PR_URL = READY_ON_GITHUB.pageUrl;

export const WORK_FEEDBACK: WorkFeedback = {
	comments: [
		{
			kind: "SUMMARY",
			practices: ["Explain the change", "Small, focused changes"],
			postedAt: minutesBefore(40),
			permalink: `${PR_URL}#issuecomment-2211`,
		},
		{
			kind: "LINE_NOTE",
			path: "src/login/LoginScreen.tsx",
			side: "NEW",
			startLine: 12,
			endLine: 18,
			practices: ["Small, focused changes", "Tests cover the change"],
			postedAt: minutesBefore(41),
			permalink: `${PR_URL}#discussion_r3301`,
		},
		// Posted while the rest of its feedback failed: no practice is a posted fact, and no link was recorded.
		{
			kind: "LINE_NOTE",
			path: "src/login/login.css",
			startLine: 4,
			practices: [],
			postedAt: minutesBefore(41),
		},
	],
	fetchedAt: minutesBefore(1),
};

export const NO_FEEDBACK: WorkFeedback = { comments: [], fetchedAt: minutesBefore(1) };
