/**
 * The one invented story that the screenshots tell: the same people, work and feedback on every page.
 * An area that needs more answers than `workspace.ts` gives adds them in `areas/<area>.ts`, from these
 * facts, which it imports as `#screenshot-story`. Its handlers go before the ones of `workspace.ts`, because the first match answers.
 */
import type { FeedbackStopReason, ItemRef, ResultOutcome } from "@/api/types.gen";

import { ITEM_KIND } from "@/lib/item-kinds";
import { SMALLEST_COUNT } from "@/lib/small-counts";

/** Every screen is captured at this moment, so relative times read the same in every run. */
export const NOW = new Date("2026-10-20T09:30:00Z");
export const minutesAgo = (minutes: number) => new Date(NOW.getTime() - minutes * 60_000);
export const daysAgo = (days: number) => minutesAgo(days * 24 * 60).toISOString();

export const WORKSPACE = "orbit";

const telemetryService = "orbit-labs/telemetry-service";
const dashboard = "orbit-labs/dashboard";

function pullRequest(
	number: number,
	title: string,
	repository = telemetryService,
): Omit<ItemRef, "removedAt"> {
	return {
		container: repository,
		id: `pr-${number}`,
		kind: ITEM_KIND.pullRequest,
		label: `#${number}`,
		provider: "GITHUB",
		title,
		url: `https://github.com/${repository}/pull/${number}`,
	};
}

function issue(
	number: number,
	title: string,
	repository = telemetryService,
): Omit<ItemRef, "removedAt"> {
	return {
		container: repository,
		id: `issue-${number}`,
		kind: ITEM_KIND.issue,
		label: `#${number}`,
		provider: "GITHUB",
		title,
		url: `https://github.com/${repository}/issues/${number}`,
	};
}

/** Documents, conversations and boards have no number: their label is their name. */
function document(id: string, title: string, container: string): Omit<ItemRef, "removedAt"> {
	return {
		container,
		id: `document-${id}`,
		kind: ITEM_KIND.document,
		label: title,
		provider: "OUTLINE",
		title,
		url: `https://outline.example.com/doc/${id}`,
	};
}

function conversation(id: string, title: string, channel: string): Omit<ItemRef, "removedAt"> {
	return {
		container: channel,
		id: `conversation-${id}`,
		kind: ITEM_KIND.thread,
		label: "Conversation",
		provider: "SLACK",
		title,
		url: `https://slack.example.com/archives/${id}`,
	};
}

function board(id: string, title: string, team: string): Omit<ItemRef, "removedAt"> {
	return {
		container: team,
		id: `board-${id}`,
		kind: ITEM_KIND.board,
		label: title,
		provider: "FIGMA",
		title,
		url: `https://figma.example.com/board/${id}`,
	};
}

export const story = {
	workspaces: {
		orbit: { slug: WORKSPACE, name: "Orbit Labs" },
		harbour: { slug: "harbour", name: "Harbour Course" },
		nightwatch: { slug: "nightwatch", name: "Night Watch" },
		/** A design course: its only work is boards. */
		studio: { slug: "studio", name: "Studio Course" },
		/** A thesis seminar: its only work is documents. */
		seminar: { slug: "seminar", name: "Thesis Seminar" },
	},
	repositories: [telemetryService, dashboard],
	people: {
		/** The student whose own pages the screens show. */
		alex: { id: 7, login: "alex-rivera", name: "Alex Rivera" },
		/** The lecturer, who owns Orbit Labs. */
		theo: { id: 8, login: "theo-marsh", name: "Theo Marsh" },
		/** The operator of the server, who is not a member of Orbit Labs. */
		ines: { id: 9, login: "ines-okafor", name: "Ines Okafor" },
		mina: { id: 10, login: "mina-sato", name: "Mina Sato" },
		jonas: { id: 11, login: "jonas-weber", name: "Jonas Weber" },
		priya: { id: 12, login: "priya-nair", name: "Priya Nair" },
		sam: { id: 13, login: "sam-lindqvist", name: "Sam Lindqvist" },
		lea: { id: 14, login: "lea-brandt", name: "Lea Brandt" },
	},
	teams: [
		{ id: 21, name: "Telemetry", people: ["alex", "mina", "jonas"] },
		{ id: 22, name: "Dashboard", people: ["priya", "sam", "lea"] },
	],
	/** Alex's pull requests. */
	work: {
		retries: pullRequest(214, "Retry the ingest client with backoff"),
		paging: pullRequest(219, "Page the dashboard query", dashboard),
		metrics: pullRequest(223, "Export queue depth as a metric"),
		cache: pullRequest(226, "Expire cached tenant lookups"),
	},
	/** Work of the other kinds in Orbit Labs. */
	otherWork: {
		timeouts: issue(208, "Ingest stops after a provider timeout"),
		exports: issue(216, "Let lecturers export a week of samples", dashboard),
		decision: document("queue-decision", "Why the ingest queue has a limit", "Decisions"),
		handbook: document("on-call", "What to do when imports stall", "Handbook"),
		question: conversation("C01-1", "Which retry limit do we use for imports?", "#engineering"),
		status: conversation("C02-4", "Dashboard release: what is still open", "#help-with-reviews"),
		journey: board("student-journey", "How a student reads the dashboard", "Dashboard"),
		alerts: board("alert-flow", "From a stalled import to an alert", "Telemetry"),
	},
	/** Alex's open feedback. */
	feedback: {
		verify: {
			id: "01aaae34-28c2-7ac0-b404-000000000002",
			practice: {
				slug: "states-how-to-verify-the-change",
				name: "State how to verify the change",
			},
			headline: "Reviewers cannot see how to check your change",
			body: "The dashboard change gives reviewers no steps to check the second page.",
			nextStep: "Describe how to open the second page and what its result should contain.",
			isNew: true,
		},
		tests: {
			id: "01aaae34-28c2-7ac0-b404-000000000003",
			practice: {
				slug: "ships-tests-with-the-change",
				name: "Include tests with the change",
			},
			headline: "New behavior arrives without a test",
			body: "The ingest retry and the cache expiry each add behavior that has no test.",
			nextStep: "Add a test for the last retry and a test for an expired cache entry.",
			isNew: false,
		},
	},
	/** Alex's mentoring plan with Theo. The step is due on the Friday after `NOW`. */
	plan: { name: "First release", nextStep: "Write the first test plan", due: "2026-10-23" },
	goal: "Explain my changes so that a reviewer can check them alone",
	/** Since when Slack refuses the connection of Orbit Labs. */
	slackRefusedSince: daysAgo(1),
	/** The practice whose update from the catalog waits for a decision. */
	waitingUpdate: { slug: "describe-what-and-why", name: "Describe what changed and why" },
} as const;

/** The rest of the course. They have no work of their own in the lists, but count wherever people count. */
const classmates = [
	{ id: 101, login: "amara-diallo", name: "Amara Diallo" },
	{ id: 102, login: "ben-fischer", name: "Ben Fischer" },
	{ id: 103, login: "carla-mendes", name: "Carla Mendes" },
	{ id: 104, login: "daniel-osei", name: "Daniel Osei" },
	{ id: 105, login: "emma-kowalski", name: "Emma Kowalski" },
	{ id: 106, login: "farid-haddad", name: "Farid Haddad" },
	{ id: 107, login: "grace-okoro", name: "Grace Okoro" },
	{ id: 108, login: "hugo-laurent", name: "Hugo Laurent" },
	{ id: 109, login: "ingrid-solberg", name: "Ingrid Solberg" },
	{ id: 110, login: "kenji-mori", name: "Kenji Mori" },
	{ id: 111, login: "leila-nasser", name: "Leila Nasser" },
	{ id: 112, login: "marco-ricci", name: "Marco Ricci" },
	{ id: 113, login: "nadia-petrova", name: "Nadia Petrova" },
	{ id: 114, login: "omar-aziz", name: "Omar Aziz" },
	{ id: 115, login: "paula-schmitt", name: "Paula Schmitt" },
	{ id: 116, login: "quentin-moreau", name: "Quentin Moreau" },
	{ id: 117, login: "rosa-alvarez", name: "Rosa Alvarez" },
	{ id: 118, login: "tomas-novak", name: "Tomas Novak" },
] as const;

/** Everyone in Orbit Labs, the 24 students and their lecturer. Ines Okafor is not a member. */
const { ines: _operator, ...members } = story.people;
const coursePeople = [...Object.values(members), ...classmates];

const courseTeams = [
	...story.teams.map(({ id, name, people }) => ({
		id,
		name,
		people: people.map((person) => story.people[person]),
	})),
	{ id: 23, name: "Alerts", people: classmates.slice(0, 4) },
	{ id: 24, name: "Importers", people: classmates.slice(4, 8) },
	{ id: 25, name: "Reports", people: classmates.slice(8, 13) },
	{ id: 26, name: "Access", people: classmates.slice(13) },
];

export const courseGroups = {
	packaging: {
		slug: "review-ready-work",
		name: "Packaging work for review",
		color: "sky",
		icon: "Package",
	},
	testing: {
		slug: "testing-discipline",
		name: "Testing your changes",
		color: "amber",
		icon: "TestTube",
	},
	responding: {
		slug: "acting-on-review-feedback",
		name: "Acting on review feedback",
		color: "cyan",
		icon: "MessageSquareReply",
	},
	issues: {
		slug: "actionable-issue-authoring",
		name: "Writing issues a maintainer can act on",
		color: "violet",
		icon: "FileText",
	},
	communication: {
		slug: "communication",
		name: "Communicating in the open",
		color: "violet",
		icon: "MessageCircle",
	},
	documentation: {
		slug: "decisions-and-documentation",
		name: "Recording decisions and documenting changes",
		color: "slate",
		icon: "BookText",
	},
	boards: {
		slug: "readable-boards",
		name: "Making a board others can read",
		color: "emerald",
		icon: "LayoutDashboard",
	},
} as const;

function withWorkspaceSlug<TPractice extends { name: string; group: { slug: string } }>(
	practice: TPractice,
) {
	return {
		...practice,
		workspacePracticeSlug: `${practice.group.slug}-${practice.name.toLowerCase().replaceAll(/[^a-z0-9]+/gu, "-")}`,
	};
}

const pullRequestPractices = (
	[
		{
			...story.waitingUpdate,
			group: courseGroups.packaging,
			active: true,
			problem: "The description lists files, but gives no reason for the change.",
		},
		{
			...story.feedback.verify.practice,
			group: courseGroups.packaging,
			active: true,
			problem: story.feedback.verify.headline,
		},
		{
			slug: "keep-the-change-reviewable",
			name: "Keep the change reviewable",
			group: courseGroups.packaging,
			active: true,
			problem: "The unrelated configuration changes make it hard to review the fix.",
		},
		{
			...story.feedback.tests.practice,
			group: courseGroups.testing,
			active: true,
			problem: story.feedback.tests.headline,
		},
		{
			slug: "exercise-the-failure-path",
			name: "Exercise the failure path",
			group: courseGroups.testing,
			active: true,
			problem: "The tests exercise the success path and leave the failure unchecked.",
		},
		{
			slug: "name-the-test-behaviour",
			name: "Name the behavior that the test checks",
			group: courseGroups.testing,
			active: false,
			problem: "The test name gives no expected behavior.",
		},
		{
			slug: "engaging-with-inline-review-comments",
			name: "Respond to each review comment",
			group: courseGroups.responding,
			active: true,
			problem: "A review comment still needs a reply or an edit.",
		},
		{
			slug: "show-what-changed-after-review",
			name: "Show what changed after review",
			group: courseGroups.responding,
			active: false,
			problem: "The follow-up omits the change made in response to review.",
		},
	] as const
).map((practice) => withWorkspaceSlug({ ...practice, itemKind: ITEM_KIND.pullRequest }));

/** A practice reads one kind of work, so each other kind has its own. */
const otherPractices = (
	[
		{
			slug: "issue-states-an-actionable-problem",
			name: "State a problem a maintainer can act on",
			group: courseGroups.issues,
			itemKind: ITEM_KIND.issue,
			problem: "The issue names the failure, but not how to see it.",
		},
		{
			slug: "issue-has-checkable-outcome",
			name: "Define a checkable outcome",
			group: courseGroups.issues,
			itemKind: ITEM_KIND.issue,
			problem: "Nobody can tell from the issue when it is done.",
		},
		{
			slug: "asks-answerable-questions",
			name: "Ask questions a teammate can answer",
			group: courseGroups.communication,
			itemKind: ITEM_KIND.thread,
			problem: "The question leaves out what was already tried.",
		},
		{
			slug: "records-significant-decisions-with-rationale",
			name: "Record significant decisions and the rationale",
			group: courseGroups.documentation,
			itemKind: ITEM_KIND.document,
			problem: "The document gives the decision, but not what else was considered.",
		},
		{
			slug: "name-what-each-area-shows",
			name: "Name what each area of the board shows",
			group: courseGroups.boards,
			itemKind: ITEM_KIND.board,
			problem: "Two groups of notes have no heading.",
		},
		{
			slug: "connect-each-step-to-the-next",
			name: "Connect each step to the next",
			group: courseGroups.boards,
			itemKind: ITEM_KIND.board,
			problem: "A connector ends beside a step, so the order is open to guesses.",
		},
	] as const
).map((practice) => withWorkspaceSlug({ ...practice, active: true }));

const coursePractices = [...pullRequestPractices, ...otherPractices];
type CoursePractice = (typeof coursePractices)[number];

const pullRequestWork = [
	{ item: story.work.retries, person: story.people.alex },
	{ item: story.work.paging, person: story.people.alex },
	{ item: story.work.metrics, person: story.people.alex },
	{ item: story.work.cache, person: story.people.alex },
	{
		item: pullRequest(231, "Keep cancelled requests out of the retry queue"),
		person: story.people.mina,
	},
	{
		item: pullRequest(232, "Set a client timeout for the retry policy"),
		person: story.people.jonas,
	},
	{
		item: pullRequest(233, "Report failed dashboard requests", dashboard),
		person: story.people.priya,
	},
	{
		item: pullRequest(236, "Load only the next page of alerts", dashboard),
		person: story.people.sam,
	},
	{ item: pullRequest(238, "Set a limit for the ingest queue"), person: story.people.jonas },
	{
		item: pullRequest(241, "Record stalled imports in the dashboard", dashboard),
		person: story.people.priya,
	},
	{ item: pullRequest(243, "Recover the cursor after a timeout"), person: story.people.mina },
	{
		item: pullRequest(244, "Show the age of the oldest queued sample", dashboard),
		person: story.people.lea,
	},
] as const;

const otherWork = [
	{ item: story.otherWork.timeouts, person: story.people.mina },
	{ item: story.otherWork.decision, person: story.people.alex },
	{ item: story.otherWork.journey, person: story.people.priya },
	{ item: story.otherWork.question, person: story.people.alex },
	{ item: story.otherWork.exports, person: story.people.sam },
	{ item: story.otherWork.handbook, person: story.people.jonas },
	{ item: story.otherWork.alerts, person: story.people.alex },
	{ item: story.otherWork.status, person: story.people.lea },
] as const;

const recentReviewDays = [
	0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 5, 5, 5, 6, 6, 6, 6, 7, 9, 9, 11, 11, 11, 12, 14, 15, 15, 15, 16,
	16, 17, 20, 20, 23, 24, 26, 28, 29,
];
const previousReviewDays = [
	30, 31, 31, 34, 36, 36, 37, 40, 41, 41, 51, 52, 52, 52, 53, 54, 55, 56, 59,
];

function courseId(kind: 1 | 2 | 3 | 4, number: number): string {
	return `${kind}0000000-0000-4000-8000-${String(number).padStart(12, "0")}`;
}

function courseStatus(index: number) {
	if (index === 0) {
		return "RUNNING";
	}
	if (index === 1) {
		return "QUEUED";
	}
	if (index === 8 || index === 22) {
		return "FAILED";
	}
	if (index === 6 || index === 19 || index === 45) {
		return "CANCELLED";
	}
	return index % 8 === 4 ? "PARTIAL" : "COMPLETE";
}

interface CourseWork {
	item: Omit<ItemRef, "removedAt">;
	person: { id: number; login: string; name: string };
}

/** `first` keeps the numbers of two courses, and of two kinds of work in one course, apart. */
function reviewsOf(work: readonly [CourseWork, ...CourseWork[]], days: number[], first = 0) {
	return days.map((day, position) => {
		const index = first + position;
		const status = courseStatus(index);
		const minutes = day * 1440 + (index < 2 ? 6 + index * 2 : 30 + (index % 6) * 13);
		// The review of the cache finished after the review of the metric.
		const duration = index === 3 ? 40 : 4 + ((index * 7) % 17);
		return {
			...(work[position % work.length] ?? work[0]),
			id: courseId(1, index),
			status,
			createdAt: minutesAgo(minutes).toISOString(),
			completedAt:
				status === "QUEUED" || status === "RUNNING"
					? null
					: minutesAgo(minutes - duration).toISOString(),
			costCents:
				status === "QUEUED" || status === "RUNNING" || status === "CANCELLED"
					? 0
					: 17 + ((index * 23) % 147),
			origin: index % 7 === 0 ? "REQUEST" : "EVENT",
		} as const;
	});
}

const newestFirst = (left: { createdAt: string }, right: { createdAt: string }) =>
	right.createdAt.localeCompare(left.createdAt);

function courseOutcome(index: number, practice: number): ResultOutcome {
	const spot = (index * 3 + practice) % 10;
	if ((practice === 6 && spot < 7) || spot === 8) {
		return "DOES_NOT_APPLY";
	}
	if ((practice === 4 && spot < 5) || spot === 9) {
		return "COULD_NOT_DETERMINE";
	}
	return spot < 3 ? "NOT_MET" : "MET";
}

const alexCardReviews = [
	{ card: story.feedback.verify, evidence: [13, 2], cleanWork: [3] },
	{ card: story.feedback.tests, evidence: [15, 12], cleanWork: [] },
] as const;

const alexCardResults = new Map<string, ResultOutcome>(
	alexCardReviews.flatMap(({ card, evidence, cleanWork }) => [
		...evidence.map(
			(review) => [`${courseId(1, review)}/${card.practice.slug}`, "NOT_MET"] as const,
		),
		...cleanWork.map((review) => [`${courseId(1, review)}/${card.practice.slug}`, "MET"] as const),
	]),
);

function observationsOf(
	reviews: ReturnType<typeof reviewsOf>,
	practices: readonly CoursePractice[],
	first = 0,
) {
	return reviews.flatMap((review, order) => observationsOfReview(review, practices, first + order));
}

function observationsOfReview(
	review: ReturnType<typeof reviewsOf>[number],
	practices: readonly CoursePractice[],
	index: number,
) {
	const { completedAt } = review;
	if (completedAt === null || (review.status !== "COMPLETE" && review.status !== "PARTIAL")) {
		return [];
	}
	return practices.flatMap((practice, position) => {
		if (practice.itemKind !== review.item.kind) {
			return [];
		}
		// A review of a pull request leaves some of its many practices out.
		const leftOut = practice.itemKind === ITEM_KIND.pullRequest && (index + position) % 3 === 0;
		const featured = alexCardResults.get(`${review.id}/${practice.slug}`);
		if (featured === undefined && (leftOut || (!practice.active && index < 19))) {
			return [];
		}
		const number = index * pullRequestPractices.length + position;
		const earlyPage =
			review.id === courseId(1, 49) && practice.slug === story.feedback.verify.practice.slug;
		const outcome = earlyPage ? "NOT_MET" : (featured ?? courseOutcome(index, position));
		let summary: string | undefined;
		if (earlyPage) {
			summary =
				"The description says the query supports paging. It gives no steps for checking the second page.";
		} else if (featured === "MET") {
			summary =
				"The description asks the reviewer to change the tenant name, wait for the cache to expire and check that the new name appears.";
		} else if (review.id === courseId(1, 3011)) {
			summary =
				"The method compares the two archives by year and explains why the third archive was excluded.";
		} else if (outcome === "NOT_MET") {
			summary = practice.problem;
		}
		const markedIncorrect =
			!earlyPage && featured === undefined && outcome === "NOT_MET" && number % 13 === 1;
		return [
			{
				id: courseId(2, number),
				reviewId: review.id,
				practice,
				outcome,
				recordedAt: completedAt,
				summary,
				markedIncorrectAt: markedIncorrect ? minutesAgo(1).toISOString() : null,
				problem:
					outcome === "NOT_MET" ? { id: courseId(3, number), summary: practice.problem } : null,
			},
		];
	});
}

const withholdingReasons = [
	"ITEM_MERGED",
	"FEEDBACK_OFF",
	"WORK_CHANGED",
	"RESULT_MARKED_INCORRECT",
] as const;

const feedbackStates = [
	"DELIVERED",
	"READY",
	"DELIVERED",
	"UNCONFIRMED",
	"WITHHELD",
	"FAILED",
	"DELIVERED",
	"REJECTED",
] as const;

function courseStopReason(
	state: (typeof feedbackStates)[number],
	index: number,
): FeedbackStopReason | null {
	if (state === "UNCONFIRMED") {
		return "DELIVERY_UNCONFIRMED";
	}
	return state === "WITHHELD" || state === "REJECTED"
		? (withholdingReasons[Math.floor(index / 3) % withholdingReasons.length] ?? null)
		: null;
}

type CourseObservation = ReturnType<typeof observationsOf>[number];

const judged = ({ outcome }: CourseObservation) => outcome === "MET" || outcome === "NOT_MET";

/**
 * Orbit composes feedback in batches. Each practice and state in a batch meets the review-count floor
 * on its own day, so the calendar and its links show the same readings for any whole-day window.
 */
function courseFeedback(observations: readonly CourseObservation[]) {
	const byPractice = new Map<CoursePractice, CourseObservation[]>();
	for (const row of observations) {
		if (
			!judged(row) ||
			!(
				row.practice.itemKind === ITEM_KIND.pullRequest ||
				row.practice.itemKind === ITEM_KIND.issue ||
				row.practice.itemKind === ITEM_KIND.thread
			)
		) {
			continue;
		}
		const batch = byPractice.get(row.practice);
		if (batch) {
			batch.push(row);
		} else {
			byPractice.set(row.practice, [row]);
		}
	}
	return [...byPractice].flatMap(([practice, rows], practiceIndex) => {
		const onPullRequest = practice.itemKind === ITEM_KIND.pullRequest;
		const ordered = rows.sort((left, right) => left.recordedAt.localeCompare(right.recordedAt));
		const batches = Math.floor(ordered.length / SMALLEST_COUNT);
		return Array.from({ length: batches }, (_, batch) => {
			const first = batch * SMALLEST_COUNT;
			const last = batch === batches - 1 ? ordered.length : first + SMALLEST_COUNT;
			const selected = ordered.slice(first, last);
			const createdAt = selected.at(-1)?.recordedAt ?? NOW.toISOString();
			const newerBatch = batches - batch - 1;
			const batchState = onPullRequest
				? (feedbackStates[(practiceIndex + newerBatch) % feedbackStates.length] ?? "DELIVERED")
				: "DELIVERED";
			return selected.map((observation, index) => {
				const featured = alexCardReviews.find(
					({ card, evidence }) =>
						card.practice.slug === observation.practice.slug &&
						courseId(1, evidence[1]) === observation.reviewId,
				);
				const state = featured ? "DELIVERED" : batchState;
				const at = featured
					? new Date(Date.parse(observation.recordedAt) + 30_000).toISOString()
					: createdAt;
				const destination =
					!featured &&
					onPullRequest &&
					(state === "FAILED" || state === "UNCONFIRMED" || index % 3 !== 0)
						? "ON_WORK"
						: "PRACTICE_PAGE";
				return {
					id: featured?.card.id ?? observation.id.replace(/^2/u, "4"),
					reviewId: observation.reviewId,
					resultId: observation.id,
					createdAt: at,
					deliveredAt:
						state === "DELIVERED" || (state === "UNCONFIRMED" && index % 2 === 0) ? at : null,
					destination,
					state,
					stopReason: courseStopReason(state, index),
					body:
						featured?.card.body ??
						observation.problem?.summary ??
						"The evidence shows how this work follows the practice.",
				} as const;
			});
		}).flat();
	});
}

const earlyDashboard = {
	item: pullRequest(181, "Add pages to the list of alerts", dashboard),
	person: story.people.alex,
};
const pullRequestReviews = reviewsOf(pullRequestWork, [...recentReviewDays, ...previousReviewDays])
	.map((review, index) => (index === 49 ? { ...review, ...earlyDashboard } : review))
	.sort(newestFirst);
const pullRequestObservations = observationsOf(pullRequestReviews, pullRequestPractices);

/** The first number of the reviews of other work in Orbit Labs; pull requests stay below it. */
const OTHER = 100;
const otherReviews = reviewsOf(
	otherWork,
	[1, 1, 2, 3, 4, 5, 8, 8, 10, 13, 15, 18, 22, 27, 32, 35, 39, 43, 47, 55],
	OTHER,
).sort(newestFirst);
const otherObservations = observationsOf(otherReviews, otherPractices, OTHER);

const byRecordedAt = (left: { recordedAt: string }, right: { recordedAt: string }) =>
	right.recordedAt.localeCompare(left.recordedAt);

/** Use these records to derive counts and lists for the same course. */
export const orbitCourse = {
	...story.workspaces.orbit,
	people: coursePeople,
	teams: courseTeams,
	groups: courseGroups,
	practices: coursePractices,
	work: [...pullRequestWork, earlyDashboard, ...otherWork],
	reviews: [...pullRequestReviews, ...otherReviews].sort(newestFirst),
	observations: [...pullRequestObservations, ...otherObservations].sort(byRecordedAt),
	feedback: courseFeedback([...pullRequestObservations, ...otherObservations]).sort(newestFirst),
	models: { review: "GPT-4o mini", chat: "GPT-4o mini", sharedCapUsd: 100 },
};

export const orbitPersonalLatestReview = orbitCourse.reviews
	.filter(
		({ person, completedAt, status }) =>
			person.id === story.people.alex.id && completedAt !== null && status === "COMPLETE",
	)
	.sort((left, right) => (right.completedAt ?? "").localeCompare(left.completedAt ?? ""))[0];

const alexReviewsById = new Map(
	orbitCourse.reviews
		.filter(({ person }) => person.id === story.people.alex.id)
		.map((review) => [review.id, review]),
);
export const orbitPersonalResults = orbitCourse.observations
	.flatMap((observation) => {
		const review = alexReviewsById.get(observation.reviewId);
		return review === undefined
			? []
			: [{ ...observation, recordedAt: observation.recordedAt, review }];
	})
	.sort(
		(left, right) =>
			right.recordedAt.localeCompare(left.recordedAt) || right.id.localeCompare(left.id),
	);

const releaseTeamLogins = new Set([
	...orbitCourse.teams.slice(0, 2).flatMap(({ people }) => people.map(({ login }) => login)),
	"amara-diallo",
]);
export const orbitPlanAudience = orbitCourse.people.filter(({ login }) =>
	releaseTeamLogins.has(login),
);

function alexWorkFor(practice: string, number: number) {
	const review = orbitCourse.reviews.find(({ id }) => id === courseId(1, number));
	const result = orbitCourse.observations.find(
		({ reviewId, practice: checked }) => reviewId === review?.id && checked.slug === practice,
	);
	if (review === undefined || result === undefined) {
		throw new Error(`Missing Orbit Labs result for ${practice} in review ${number}`);
	}
	return {
		item: review.item,
		resultId: result.id,
		reviewId: review.id,
		recordedAt: result.recordedAt,
	};
}

/** The two personal cards refer to the same observations and deliveries as the course lists. */
export const orbitPersonalFeedback = alexCardReviews.map(({ card, evidence, cleanWork }) => {
	const delivery = orbitCourse.feedback.find(({ id }) => id === card.id);
	if (delivery?.deliveredAt == null) {
		throw new Error(`Missing Orbit Labs delivery for ${card.id}`);
	}
	return {
		...card,
		practice: {
			...card.practice,
			group: card.id === story.feedback.verify.id ? courseGroups.packaging : courseGroups.testing,
		},
		preparedAt: delivery.deliveredAt,
		evidence: evidence.map((review) => alexWorkFor(card.practice.slug, review)),
		cleanWork: cleanWork.map((review) => alexWorkFor(card.practice.slug, review)),
		cleanNeeded: 3,
	};
});

/** A workspace that has yet to connect a repository or start its first review. */
export const harbourCourse = story.workspaces.harbour;

/** A course whose work is of one kind only: nothing on its pages may speak of anything else. */
function courseOfOneKind(
	workspace: { slug: string; name: string },
	work: readonly [CourseWork, ...CourseWork[]],
	first: number,
) {
	const itemKind = work[0].item.kind;
	const practices = otherPractices.filter((practice) => practice.itemKind === itemKind);
	const reviews = reviewsOf(
		work,
		[1, 2, 2, 4, 6, 7, 9, 13, 16, 21, 26, 33, 38, 45, 52],
		first,
	).sort(newestFirst);
	const observations = observationsOf(reviews, practices, first);
	return {
		...workspace,
		people: [story.people.theo, ...new Map(work.map(({ person }) => [person.id, person])).values()],
		groups: [...new Map(practices.map(({ group }) => [group.slug, group])).values()],
		practices,
		work,
		reviews,
		observations,
		feedback: [],
	};
}

/** Only boards, from Figma: its feedback stands in the plugin. */
export const studioCourse = courseOfOneKind(
	story.workspaces.studio,
	[
		{
			item: board("first-visit", "The first visit to the library", "Library"),
			person: story.people.priya,
		},
		{ item: board("loan", "How a loan is extended", "Library"), person: story.people.sam },
		{ item: board("signs", "Signs for the new station", "Station"), person: story.people.mina },
		{
			item: board("tickets", "Buying a ticket without an app", "Station"),
			person: story.people.alex,
		},
	],
	2000,
);

/** Only documents, from Outline. Its reviews end with results, not with feedback. */
export const seminarCourse = courseOfOneKind(
	story.workspaces.seminar,
	[
		{
			item: document("outline-mina", "Outline: noise in city schools", "Outlines"),
			person: story.people.mina,
		},
		{
			item: document("outline-jonas", "Outline: reading on small screens", "Outlines"),
			person: story.people.jonas,
		},
		{
			item: document("method-lea", "Method: whom we ask and why", "Methods"),
			person: story.people.lea,
		},
		{
			item: document("method-alex", "Method: comparing two archives", "Methods"),
			person: story.people.alex,
		},
	],
	3000,
);
