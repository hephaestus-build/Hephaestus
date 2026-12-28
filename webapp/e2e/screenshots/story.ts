/**
 * The one invented story that the screenshots tell: the same people, work and feedback on every page.
 * An area that needs more answers than `workspace.ts` gives adds them in `areas/<area>.ts`, from these
 * facts, which it imports as `#screenshot-story`. Its handlers go before the ones of `workspace.ts`, because the first match answers.
 */
import type { FeedbackStopReason, ItemRef, ResultOutcome } from "@/api/types.gen";

/** Every screen is captured at this moment, so relative times read the same in every run. */
export const NOW = new Date("2026-10-20T09:30:00Z");
export const minutesAgo = (minutes: number) => new Date(NOW.getTime() - minutes * 60_000);
export const daysAgo = (days: number) => minutesAgo(days * 24 * 60).toISOString();

export const WORKSPACE = "orbit";

const telemetryService = "orbit-labs/telemetry-service";
const dashboard = "orbit-labs/dashboard";

function pullRequest(number: number, title: string, repository = telemetryService) {
	return {
		container: repository,
		id: `pr-${number}`,
		kind: "scm.pull_request",
		label: `#${number}`,
		provider: "GITHUB",
		title,
		url: `https://github.com/${repository}/pull/${number}`,
	} satisfies ItemRef;
}

const courseGroups = {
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
} as const;

export const story = {
	workspaces: {
		orbit: { slug: WORKSPACE, name: "Orbit Labs" },
		harbour: { slug: "harbour", name: "Harbour Course" },
		nightwatch: { slug: "nightwatch", name: "Night Watch" },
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
	/** Alex's open feedback. */
	feedback: {
		verify: {
			id: "01aaae34-28c2-7ac0-b404-000000000002",
			practice: {
				slug: "states-how-to-verify-the-change",
				name: "State how to verify the change",
				group: courseGroups.packaging,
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
				group: courseGroups.testing,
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

const coursePractices = (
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
).map((practice) => ({
	...practice,
	workspacePracticeSlug: `${practice.group.slug}-${practice.name.toLowerCase().replaceAll(/[^a-z0-9]+/gu, "-")}`,
}));

const courseWork = [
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

const recentReviewDays = [
	0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 5, 5, 5, 6, 6, 6, 6, 7, 9, 9, 11, 11, 11, 12, 14, 15, 15, 15, 16,
	16, 17, 20, 20, 23, 24, 26, 28, 29,
];
const previousReviewDays = [
	30, 31, 31, 34, 36, 36, 37, 40, 41, 41, 44, 46, 46, 46, 48, 52, 53, 56, 59,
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

const courseReviews = [...recentReviewDays, ...previousReviewDays]
	.map((days, index) => {
		const work = courseWork[index % courseWork.length] ?? courseWork[0];
		const status = courseStatus(index);
		const minutes = days * 1440 + (index < 2 ? 6 + index * 2 : 30 + (index % 6) * 13);
		// Alex's clean cache review completed after the metric review that raised the pattern.
		const duration = index === 3 ? 40 : 4 + ((index * 7) % 17);
		return {
			...work,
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
	})
	.sort((left, right) => right.createdAt.localeCompare(left.createdAt));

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

const courseObservations = courseReviews.flatMap((review, index) => {
	if (
		review.completedAt === null ||
		(review.status !== "COMPLETE" && review.status !== "PARTIAL")
	) {
		return [];
	}
	return coursePractices.flatMap((practice, position) => {
		const featured = alexCardResults.get(`${review.id}/${practice.slug}`);
		if (
			featured === undefined &&
			((index + position) % 3 === 0 || (!practice.active && index < 19))
		) {
			return [];
		}
		const number = index * coursePractices.length + position;
		const outcome = featured ?? courseOutcome(index, position);
		const markedIncorrect = featured === undefined && outcome === "NOT_MET" && number % 13 === 1;
		return [
			{
				id: courseId(2, number),
				reviewId: review.id,
				practice,
				outcome,
				recordedAt: review.completedAt,
				markedIncorrectAt: markedIncorrect ? minutesAgo(1).toISOString() : null,
				problem:
					outcome === "NOT_MET" ? { id: courseId(3, number), summary: practice.problem } : null,
			},
		];
	});
});

const withholdingReasons = [
	"ITEM_MERGED",
	"FEEDBACK_OFF",
	"WORK_CHANGED",
	"RESULT_MARKED_INCORRECT",
] as const;

function courseFeedbackState(index: number) {
	if (index === 2 || index === 21) {
		return "FAILED";
	}
	const slot = index % 24;
	if (slot === 4) {
		return "UNCONFIRMED";
	}
	if (slot === 8) {
		return "READY";
	}
	if (slot === 11) {
		return "REJECTED";
	}
	if (slot === 14) {
		return "REPLACED";
	}
	return slot % 3 === 0 ? "WITHHELD" : "DELIVERED";
}

function courseStopReason(
	state: ReturnType<typeof courseFeedbackState>,
	index: number,
): FeedbackStopReason | null {
	if (state === "UNCONFIRMED") {
		return "DELIVERY_UNCONFIRMED";
	}
	return state === "WITHHELD" || state === "REJECTED"
		? (withholdingReasons[Math.floor(index / 3) % withholdingReasons.length] ?? null)
		: null;
}

const courseFeedback = courseObservations
	.filter(({ outcome }) => outcome === "MET" || outcome === "NOT_MET")
	.flatMap((observation, index) => {
		const featured = alexCardReviews.find(
			({ card, evidence }) =>
				card.practice.slug === observation.practice.slug &&
				courseId(1, evidence[1]) === observation.reviewId,
		);
		if (featured === undefined && index % 5 === 4) {
			return [];
		}
		const state = featured === undefined ? courseFeedbackState(index) : "DELIVERED";
		const scheduledDestination = (["ON_WORK", "PRACTICE_PAGE", "CONVERSATION"] as const)[
			Math.floor(index / 3) % 3
		];
		let destination = scheduledDestination ?? "PRACTICE_PAGE";
		if (featured !== undefined) {
			destination = "PRACTICE_PAGE";
		} else if (state === "FAILED" || state === "UNCONFIRMED") {
			destination = "ON_WORK";
		}
		const stopReason = courseStopReason(state, index);
		return [
			{
				id: featured?.card.id ?? courseId(4, index),
				reviewId: observation.reviewId,
				resultId: observation.id,
				createdAt: observation.recordedAt,
				deliveredAt:
					state === "DELIVERED" || (state === "UNCONFIRMED" && index % 2 === 0)
						? observation.recordedAt
						: null,
				destination,
				state,
				stopReason,
				body:
					featured?.card.body ??
					observation.problem?.summary ??
					"The evidence shows how this change follows the practice.",
			} as const,
		];
	});

/** Use these records to derive counts and lists for the same course. */
export const orbitCourse = {
	...story.workspaces.orbit,
	people: coursePeople,
	teams: courseTeams,
	groups: courseGroups,
	practices: coursePractices,
	work: courseWork,
	reviews: courseReviews,
	observations: courseObservations,
	feedback: courseFeedback,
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
		return review === undefined || observation.recordedAt === null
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
	if (review === undefined || result === undefined || result.recordedAt === null) {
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
		preparedAt: delivery.deliveredAt,
		evidence: evidence.map((review) => alexWorkFor(card.practice.slug, review)),
		cleanWork: cleanWork.map((review) => alexWorkFor(card.practice.slug, review)),
		cleanNeeded: 3,
	};
});

/** An intentionally quiet workspace with one review and the practice it checked. */
const harbourWork = {
	item: pullRequest(11, "Add a link to the course calendar", "harbour-course/course-site"),
	person: story.people.lea,
};
const harbourReview = {
	...harbourWork,
	id: courseId(1, 1000),
	status: "COMPLETE",
	origin: "REQUEST",
	createdAt: daysAgo(5),
	completedAt: minutesAgo(5 * 1440 - 4).toISOString(),
} as const;
export const harbourCourse = {
	...story.workspaces.harbour,
	groups: [courseGroups.packaging],
	practices: [coursePractices[0]],
	work: [harbourWork],
	reviews: [harbourReview],
	observations: [
		{
			id: courseId(2, 1000),
			reviewId: harbourReview.id,
			practice: coursePractices[0],
			outcome: "MET",
			recordedAt: harbourReview.completedAt,
			markedIncorrectAt: null,
			problem: null,
		},
	],
	feedback: [],
} as const;
