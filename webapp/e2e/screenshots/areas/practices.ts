import { HttpResponse, http } from "msw";
import { z } from "zod";

import { daysAgo, orbitCourse, seminarCourse, story, WORKSPACE } from "#screenshot-story";
import type {
	CatalogPracticePreview,
	PracticeActivity,
	Trial,
	ReviewResultDetail,
	PracticeComparison,
	PracticeComparisonMatrix,
	ComparisonPlan,
	SavedCase,
	Problem,
	CatalogPracticeSummary,
	FeedbackModeRollup,
	FeedbackSettings,
	PracticeDefinition,
	PracticeProfileOverview,
	MemberPractice,
	Page,
	Practice,
	PracticeDraft,
	PracticeReleaseProposal,
	OffsetPageDtoPracticeTestSummary,
	OffsetPageDtoItemRef,
	PracticeVersion,
	PracticeWorkflow,
	PracticesAcrossWorkspace,
	PracticesAcrossWorkspaceTiles,
	ResultList,
	ResultDetail,
	WorkspaceSplit,
	WorkspaceMembership,
} from "@/api/types.gen";
import {
	zChangePracticeSendingRequest,
	zComparisonRequest,
	zSaveCaseRequest,
	zCaseNote,
	zStartTrialRequest,
	zPublishPracticeVersionsRequest,
	zSavePracticeDraftRequest,
	zUsePracticeVersionsRequest,
} from "@/api/zod.gen";
import { practiceGroup, releaseProposal } from "@/areas/practices/admin/practices/fixtures";
import { practiceSettings } from "@/areas/practices/admin/practices/review/fixtures";
import { reviewStep } from "@/areas/reviews/admin/practice-reviews/review-step-fixtures";
import type { Wire } from "@/lib/dates";
import { ITEM_KIND } from "@/lib/item-kinds";
import {
	catalogOrigin,
	chosenFeedbackMode,
	definitionOf,
	inheritedFeedbackMode,
	mockPracticeOf,
	mockPracticeDefinitionOptions,
} from "@/mocks/fixtures/practice";

const ws = `*/workspaces/${WORKSPACE}`;
const groups = Object.values(orbitCourse.groups).map((definition, position) =>
	practiceGroup({ ...definition, id: String(position + 1), position }),
);
const group = practiceGroup({ ...orbitCourse.groups.packaging });
const orbitSlugs = new Map<string, string>(
	orbitCourse.practices.map(({ slug, workspacePracticeSlug }) => [slug, workspacePracticeSlug]),
);

export function orbitPracticeSlug(slug: string) {
	const practiceSlug = orbitSlugs.get(slug);
	if (practiceSlug === undefined) {
		throw new Error(`Unknown practice in Orbit Labs: ${slug}`);
	}
	return practiceSlug;
}

const verificationGuidance = {
	whyItMatters: "Reviewers need a way to confirm that the change works.",
	whatGoodLooksLike: "Give reviewers the steps they need to check your change.",
	goingWell: null,
	visual: {
		svg: '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 212">\n  <text class="pv-fill-ink" x="0" y="16" font-size="16" font-weight="600">Check left out</text>\n  <rect class="pv-fill-surface pv-stroke-muted" x="0.75" y="32.75" width="302.5" height="150.5" rx="8" stroke-width="1.5"/>\n  <g transform="translate(16 48)"><circle class="pv-stroke-ink" cx="4" cy="3" r="2.5" fill="none" stroke-width="1.5"/><path class="pv-stroke-ink" d="M4 5.5v5" fill="none" stroke-width="1.5"/><circle class="pv-stroke-ink" cx="4" cy="13" r="2.5" fill="none" stroke-width="1.5"/><circle class="pv-stroke-ink" cx="12" cy="13" r="2.5" fill="none" stroke-width="1.5"/><path class="pv-stroke-ink" d="M12 10.5V6a3 3 0 0 0-3-3H7.5" fill="none" stroke-width="1.5" stroke-linecap="round"/></g>\n  <rect class="pv-fill-muted" x="44" y="51" width="160" height="10" rx="3"/>\n  <rect class="pv-fill-muted" x="16" y="80" width="232" height="6" rx="3"/>\n  <rect class="pv-fill-muted" x="16" y="92" width="168" height="6" rx="3"/>\n  <text class="pv-fill-muted" x="16" y="123" font-size="15">Fixed the login flow</text>\n  <text class="pv-fill-muted" x="0" y="208" font-size="15">Change waits</text>\n  <text class="pv-fill-ink" x="336" y="16" font-size="16" font-weight="600">Check spelled out</text>\n  <rect class="pv-fill-surface pv-stroke-muted" x="336.75" y="32.75" width="302.5" height="150.5" rx="8" stroke-width="1.5"/>\n  <g transform="translate(352 48)"><circle class="pv-stroke-ink" cx="4" cy="3" r="2.5" fill="none" stroke-width="1.5"/><path class="pv-stroke-ink" d="M4 5.5v5" fill="none" stroke-width="1.5"/><circle class="pv-stroke-ink" cx="4" cy="13" r="2.5" fill="none" stroke-width="1.5"/><circle class="pv-stroke-ink" cx="12" cy="13" r="2.5" fill="none" stroke-width="1.5"/><path class="pv-stroke-ink" d="M12 10.5V6a3 3 0 0 0-3-3H7.5" fill="none" stroke-width="1.5" stroke-linecap="round"/></g>\n  <rect class="pv-fill-muted" x="380" y="51" width="160" height="10" rx="3"/>\n  <rect class="pv-fill-muted" x="352" y="80" width="232" height="6" rx="3"/>\n  <rect class="pv-fill-muted" x="352" y="92" width="168" height="6" rx="3"/>\n  <text class="pv-fill-accent" x="352" y="123" font-size="15">Open login</text>\n  <text class="pv-fill-accent" x="352" y="143" font-size="15">Enter wrong password</text>\n  <text class="pv-fill-accent" x="352" y="163" font-size="15">Expect error message</text>\n  <text class="pv-fill-ink" x="336" y="208" font-size="15">Checked in minutes</text>\n</svg>',
		alt: "One pull request says “Fixed the login flow”. The other says to open the login form, enter a wrong password, and look for the error message.",
	},
	guide: {
		markdown:
			"## How to do it\n\n- Write the check for the main effect of your change, the one that your title or issue names.\n- Say where to start, such as a screen, a command, a named test or a preview that you wrote. You do not need to repeat the setup steps that your README gives.\n- Say what to do there, such as run, select, enter or restart.\n- Say what the reviewer will see when it works. For example, instead of “Fixed the login flow”, write “Sign in with a wrong password. The form says that the password is wrong”.\n- If the check needs a key, a device or test data, say how to get it.\n\n## When it does not apply\n\n- The change is empty.\n- The change only fixes whitespace or formatting, or moves files without changing them.\n- The change only adds planning notes.\n- The change only adds a diagram and the README text that explains it.\n- The change only explains the design or a tool in the README, with no setup, run or deploy steps.\n- The change only adds or removes starter code, such as an unused “Hello World” view or Xcode’s placeholder text.\n\nIt still applies when the change adds setup, run or deploy steps, or changes settings, dependencies, tests or build scripts.\nIt also applies when starter code sits beside a real change.\n\n## Common mistakes\n\n- Thinking that you need a long, numbered test plan. One sentence that names where to look and what is there now can be enough. An example is “The settings screen now shows a dark mode switch”.\n- Writing “Testing: N/A” or leaving the heading empty. That tells the reviewer nothing. Instead, write the check, or name the issue whose acceptance criteria give it, such as with “Closes #12”.\n- Listing the parts that you added, such as “a service, a model and a view”. Instead, say what the reviewer will now see.\n- Leaving a check that names a button or a screen that the change does not have. Instead, update the check to match the button or screen that the change has.\n\n## Sources\n\n- [Merge request workflow](https://docs.gitlab.com/development/contributing/merge_request_workflow/), GitLab. Its definition of done asks for the steps or setup that reviewers need to see the change.\n- [Differential user guide: test plans](https://we.phorge.it/book/phorge/article/differential_test_plans/), Phorge, the maintained fork of the Phabricator code review tool. A test plan lists repeatable steps, with enough detail that someone new to the change can check how it behaves.\n- [Commit message style guide](https://fuchsia.dev/fuchsia-src/contribute/commit-message-style-guide), Fuchsia project at Google. A `Test:` line tells reviewers which tests ran, and complex test steps go in a linked issue.",
		figures: {},
	},
};
const verify = mockPracticeOf({
	id: "214",
	...story.feedback.verify.practice,
	slug: orbitPracticeSlug(story.feedback.verify.practice.slug),
	definition: definitionOf({
		name: story.feedback.verify.practice.name,
		criteria:
			"Check that the description gives a reviewer steps and an expected result for the main behavior change.",
		guidance: verificationGuidance,
	}),
	version: { number: 7 },
});
const waiting = mockPracticeOf({
	id: "219",
	...story.waitingUpdate,
	slug: orbitPracticeSlug(story.waitingUpdate.slug),
	definition: definitionOf({
		name: story.waitingUpdate.name,
		criteria: "Check that the description says what changed and gives a reason for the change.",
		guidance: {
			whyItMatters:
				"A reviewer needs to know what problem the change solves. A clear reason helps them decide whether the change fits the work.",
			whatGoodLooksLike:
				"Describe the behavior that changes. Explain who needs it and what happened before. Link to the issue if it gives more context.",
			goingWell: null,
			visual: null,
			guide: {
				markdown:
					"## Give the change a reason\n\n1. Say what happened before the change. Use a word that the person who saw the problem would recognize.\n2. Say what happens now and why it helps. Name an important choice if a reviewer needs to assess it.\n3. Link to an issue that gives more detail. Keep the main reason in the description so the reviewer can start there.\n\n## Examples\n\n**Clear:** The dashboard loads one page of alerts at a time. Opening it used to fetch all alerts, which took several seconds for teams with a long history.\n\n**Too vague:** Improve dashboard pagination.\n\nThe first description tells the reviewer which behavior to look for and why the team needs it.",
				figures: {},
			},
		},
	}),
	position: 1,
	version: { number: 7 },
	catalogOrigin: catalogOrigin(story.waitingUpdate.slug, "UPDATE_WAITING"),
});
const newPractice = {
	...mockPracticeOf({
		id: "223",
		...story.feedback.tests.practice,
		slug: orbitPracticeSlug(story.feedback.tests.practice.slug),
		definition: definitionOf({
			name: story.feedback.tests.practice.name,
			criteria:
				"Check whether the change includes a test that would fail if the new behavior stopped working.",
			guidance: exampleGuidance(
				"A test for the new behavior helps the next developer keep it working.",
				"Add a test for the behavior you changed. Check an outcome that would have failed before the change.",
				"A test gives the ingest client two temporary errors and verifies that the third attempt succeeds.",
				"A test calls the new retry method and checks that it returns a value.",
			),
		}),
		groupSlug: orbitCourse.groups.testing.slug,
		position: 0,
		feedbackMode: chosenFeedbackMode("OFF"),
	}),
	sendingDecided: false,
};

function exampleGuidance(
	whyItMatters: string,
	whatGoodLooksLike: string,
	good: string,
	weak: string,
) {
	return {
		whyItMatters,
		whatGoodLooksLike,
		goingWell: null,
		visual: null,
		guide: { markdown: `## Examples\n\n**Clear:** ${good}\n\n**Too vague:** ${weak}`, figures: {} },
	};
}

const examples: Partial<
	Record<(typeof orbitCourse.practices)[number]["slug"], PracticeDefinition["guidance"]>
> = {
	"keep-the-change-reviewable": exampleGuidance(
		"A focused change makes it easier to find mistakes and understand what caused them.",
		"Keep changes for one purpose together. Move unrelated edits into a separate pull request.",
		"The retry change adds a time limit and a test for its effect.",
		"The same change also renames dashboard files and updates an unrelated setting.",
	),
	"exercise-the-failure-path": exampleGuidance(
		"Failures are harder to check by hand and often reveal missing cleanup or a misleading message.",
		"Make a dependency fail and check what the user or caller gets back.",
		"Force the ingest request to time out and check that its queue entry is kept for another attempt.",
		"Check only that a request finishes when the dependency is available.",
	),
	"name-the-test-behaviour": exampleGuidance(
		"A clear test name tells a teammate what broke before they open the file.",
		"Name the condition and the expected result in the test name.",
		"Keeps a timed-out request in the retry queue.",
		"Test retry case 2.",
	),
	"engaging-with-inline-review-comments": exampleGuidance(
		"A reply helps the reviewer see what happened to the question they raised.",
		"Reply with what you changed or why the code should stay as it is. Point to the change if it answers the question.",
		"I kept the timeout from the workspace settings and added a test for that case.",
		"Done.",
	),
	"show-what-changed-after-review": exampleGuidance(
		"A short follow-up helps the reviewer decide what to read again.",
		"Name the edit made after the last review and which concern it addresses.",
		"I moved the queue write after the cancellation check, so a cancelled request is no longer retried.",
		"Addressed review feedback.",
	),
	"issue-states-an-actionable-problem": exampleGuidance(
		"A maintainer needs enough context to see the issue before they can fix it.",
		"Say what you did, what you expected, and what happened instead.",
		"Open the alerts list, then select page 2. Page 1 stays on screen.",
		"Alerts pagination is broken.",
	),
	"issue-has-checkable-outcome": exampleGuidance(
		"A checkable outcome tells the team how they will know the issue is done.",
		"Say what a user should see or be able to do after the issue is fixed.",
		"Selecting page 2 shows the next set of alerts and keeps the selected filters.",
		"Make the alerts page better.",
	),
	"asks-answerable-questions": exampleGuidance(
		"A question with context is easier to answer in one reply.",
		"Name the goal, what you already tried, and where you need help.",
		"I need the retry count for each import. The dashboard has the total only. Where can I find the count for a single import?",
		"Can someone help with the dashboard?",
	),
	"records-significant-decisions-with-rationale": exampleGuidance(
		"A reader needs to know why the decision made sense when it was made.",
		"Name the choice, one alternative you considered, and the trade-off that led to the decision.",
		"We chose interviews because we need people's reasons for leaving the course. A survey would reach more people, but it would give us less detail.",
		"We decided to use interviews.",
	),
	"name-what-each-area-shows": exampleGuidance(
		"People should be able to read a board without its author.",
		"Give each area a title that says which part of the work it shows.",
		"Name the cards that show what happens after a timeout Retry and recovery.",
		"Name that area Part 2.",
	),
	"connect-each-step-to-the-next": exampleGuidance(
		"A clear path helps a teammate understand the order in which the work happens.",
		"Join each step to the next and label a branch when there is a choice.",
		"Connect the Timeout card to Retry and the Cancelled card to Stop.",
		"Leave arrows between several cards without showing where they end.",
	),
};

function courseDefinition(source: (typeof orbitCourse.practices)[number]): PracticeDefinition {
	const base = definitionOf({ name: source.name });
	const guidance = examples[source.slug] ?? base.guidance;
	if (source.itemKind === ITEM_KIND.pullRequest) {
		return { ...base, criteria: guidance.whatGoodLooksLike ?? source.name, guidance };
	}
	const content = {
		[ITEM_KIND.issue]: {
			source: "scm.issue.core",
			events: ["scm.issue.opened", "scm.issue.updated"],
		},
		[ITEM_KIND.thread]: {
			source: "slack.conversation.thread",
			events: ["chat.thread.settled"],
		},
		[ITEM_KIND.document]: {
			source: "docs.document.core",
			events: ["docs.document.published", "docs.document.updated"],
		},
		[ITEM_KIND.board]: {
			source: "design.work.elements",
			events: [],
		},
	}[source.itemKind];
	return {
		...base,
		criteria: guidance.whatGoodLooksLike ?? source.name,
		reviewOn: { events: content.events, state: {} },
		reads: {
			contract: base.reads.contract,
			sources: [{ source: content.source, need: "COMPLETE" }],
		},
		lineNotes: false,
		guidance,
	};
}

const remaining = orbitCourse.practices.filter(
	({ workspacePracticeSlug }) =>
		![verify.slug, waiting.slug, newPractice.slug].includes(workspacePracticeSlug),
);
const offPracticeIds = new Map<string, string>([
	["name-the-test-behaviour", "226"],
	["show-what-changed-after-review", "228"],
]);
const practices = [
	verify,
	waiting,
	newPractice,
	...remaining.map((source, position) =>
		mockPracticeOf({
			id: offPracticeIds.get(source.slug) ?? String(230 + position),
			slug: source.workspacePracticeSlug,
			kind: source.itemKind,
			groupSlug: source.group.slug,
			definition: courseDefinition(source),
			position: position + 2,
			state: source.active ? "ACTIVE" : "STOPPED",
			feedbackMode: chosenFeedbackMode(source.active ? "AUTOMATIC" : "OFF"),
		}),
	),
];
const release = buildRelease(waiting);
const fullSplit = {
	people: orbitCourse.people.length - 1,
	noneYet: 0,
	parts: [
		{ standing: "DEVELOPING", people: 6 },
		{ standing: "MIXED", people: 8 },
		{ standing: "STRENGTH", people: 10 },
	],
} satisfies WorkspaceSplit;
const testsSplit = {
	people: 18,
	noneYet: 0,
	parts: [
		{ standing: "DEVELOPING", people: 7 },
		{ standing: "MIXED", people: 5 },
		{ standing: "STRENGTH", people: 6 },
	],
} satisfies WorkspaceSplit;
const emptySplit = { people: 0, noneYet: 0, parts: [] } satisfies WorkspaceSplit;
const groupSplits = new Map<string, WorkspaceSplit>([
	[group.slug, fullSplit],
	[orbitCourse.groups.testing.slug, testsSplit],
]);
const overview = {
	groups: groups.map((row) => {
		const split = groupSplits.get(row.slug) ?? emptySplit;
		return {
			groupSlug: row.slug,
			groupName: row.name,
			groupIcon: row.icon,
			groupColor: row.color,
			split,
			yourBasis: split.people === 0 ? null : "CURRENT_REVIEWS",
			yourStanding: split.people === 0 ? null : "DEVELOPING",
			practices: practices
				.filter(({ groupSlug, state }) => groupSlug === row.slug && state !== "STOPPED")
				.map((practice) => ({
					practiceSlug: practice.slug,
					practiceName: practice.currentVersion.name ?? practice.slug,
					split: practice.slug === newPractice.slug ? emptySplit : split,
					yourBasis:
						practice.slug === newPractice.slug || split.people === 0 ? null : "CURRENT_REVIEWS",
					yourStanding:
						practice.slug === newPractice.slug || split.people === 0 ? null : "DEVELOPING",
				})),
		};
	}),
	includesEarlierReviews: false,
	openFeedback: { yours: 2, middle: null },
} satisfies PracticesAcrossWorkspace;
const tests = {
	content: [
		{ version: 7, status: "COMPLETE", costUsd: "0.042", createdAt: daysAgo(2) },
		{ version: 6, status: "CANCELLED", createdAt: daysAgo(10) },
	],
	page: 0,
	size: 25,
	totalPages: 1,
	totalElements: 2,
} satisfies Wire<OffsetPageDtoPracticeTestSummary>;

function buildRelease(practice: Practice): PracticeReleaseProposal {
	const current = practice.currentVersion.definition;
	if (current === null) {
		throw new Error("The catalog fixture needs a readable current version.");
	}
	return releaseProposal({
		practiceSlug: practice.slug,
		currentVersionId: practice.currentVersion.id,
		base: current,
		current,
		offered: { ...current, criteria: "Describe the change and explain why it is needed." },
		fields: [
			{
				field: "CRITERIA",
				changedLocally: false,
				offeredChanged: true,
				conflict: false,
				suggestion: "OFFERED",
			},
		],
	});
}

function memberPage(practice: Practice, practiceGroups = groups): Page | undefined {
	const { definition } = practice.currentVersion;
	if (definition === null || practice.state !== "ACTIVE" || !practice.sendingDecided) {
		return undefined;
	}
	const summary: MemberPractice = {
		id: practice.id,
		slug: practice.slug,
		name: definition.name,
		description: definition.guidance.whatGoodLooksLike,
		kind: practice.kind,
		group: practiceGroups.find(({ slug }) => slug === practice.groupSlug) ?? null,
		version: practice.currentVersion.number,
		reviewedBy: definition.reviewedBy.by,
		sendsFeedback: practice.feedbackMode.effective === "AUTOMATIC",
	};
	return { practice: summary, guidance: definition.guidance };
}

function versionInUse(practice: Practice): PracticeVersion {
	return {
		...practice.currentVersion,
		status: {
			needsExpectation: false,
			removed: false,
			state: "IN_USE",
			testState: "TESTED",
			workflow: { kind: "STANDARD", itemKind: practice.kind },
		},
	};
}

function workflowOf(practice: Practice): PracticeWorkflow {
	const current = versionInUse(practice);
	const changed = practice.slug === waiting.slug;
	const candidate: PracticeVersion | undefined =
		changed && current.status
			? {
					...current,
					id: "21902",
					number: current.number + 1,
					status: { ...current.status, state: "PUBLISHED" },
				}
			: undefined;
	return {
		practiceSlug: practice.slug,
		practiceState: practice.state,
		expectedVersionId: current.id,
		current,
		candidate,
		choices: [],
		changedFields: changed
			? [
					{
						field: "CRITERIA",
						before: current.definition?.criteria ?? undefined,
						after: release.offered.criteria,
					},
				]
			: [],
		standardInstructions: current.definition?.criteria ?? undefined,
		targets: [
			{
				practiceSlug: practice.slug,
				name: current.name ?? practice.slug,
				expectedVersionId: current.id,
				needsExpectation: false,
				testState: "TESTED",
			},
		],
	};
}

const ADOPTION_SLUG = "scope-one-reviewable-change";
const adoptionDefinition = definitionOf({
	name: "Keep the change reviewable",
	criteria: "Keep the pull request focused on one change.",
});
const adoption = {
	slug: ADOPTION_SLUG,
	kind: verify.kind,
	definition: adoptionDefinition,
	availability: "AVAILABLE",
	group: { slug: group.slug, disposition: "REUSE_EXISTING_GROUP", definition: group },
	inheritedFeedbackMode: "OFF",
	inheritedFeedbackModeSource: "WORKSPACE",
	inheritedWorkCopyEnabled: false,
	offeredDigest: "scope-change",
	etag: '"scope-change"',
} satisfies CatalogPracticePreview;
const catalog = [
	{
		slug: ADOPTION_SLUG,
		name: adoptionDefinition.name,
		kind: verify.kind,
		availability: "AVAILABLE",
		groupSlug: group.slug,
		groupName: group.name,
		reviewedBy: adoptionDefinition.reviewedBy,
	},
] satisfies CatalogPracticeSummary[];
const tileWindow = z.enum(["DAYS_7", "DAYS_30", "DAYS_90", "ALL_TIME"]);
const practiceMode = z.object({
	feedbackMode: z.enum(["OFF", "ON_REQUEST", "AUTOMATIC"]).nullable(),
});

function practiceRuns(reviews: typeof orbitCourse.reviews, sizes: Map<string, number>) {
	const bySize = Map.groupBy(reviews, (review) => sizes.get(review.id) ?? 1);
	return Array.from(bySize, ([count, rows]) => {
		let cents = 0;
		const seconds: number[] = [];
		for (const review of rows) {
			cents += review.costCents;
			if (review.completedAt !== null) {
				seconds.push((Date.parse(review.completedAt) - Date.parse(review.createdAt)) / 1000);
			}
		}
		seconds.sort((a, b) => a - b);
		const left = seconds[Math.floor((seconds.length - 1) / 2)];
		const right = seconds[Math.floor(seconds.length / 2)];
		return {
			practices: count,
			total: rows.length,
			failed: 0,
			withheld: 0,
			timed: seconds.length,
			medianSeconds:
				left === undefined || right === undefined ? undefined : Math.round((left + right) / 2),
			costUsd: rows.some((row) => row.costCents === 0) ? undefined : (cents / 100).toFixed(2),
		};
	});
}

function practiceActivity(
	request: Request,
	course: Pick<typeof orbitCourse, "reviews" | "observations" | "feedback">,
	entries: Practice[],
): Wire<PracticeActivity> {
	const query = new URL(request.url).searchParams;
	const from = query.get("from") ?? course.reviews.at(-1)?.createdAt ?? daysAgo(0);
	const observed = Map.groupBy(course.observations, (row) => row.reviewId);
	const sizes = new Map(Array.from(observed, ([id, rows]) => [id, rows.length] as const));
	const to =
		query.get("to") ?? new Date(new Date(daysAgo(0)).setUTCHours(24, 0, 0, 0)).toISOString();
	return {
		from,
		to,
		practices: entries.map((practice) => {
			const results = course.observations.filter(
				(o) =>
					o.practice.workspacePracticeSlug === practice.slug &&
					o.recordedAt >= from &&
					o.recordedAt < to,
			);
			const weeks = Map.groupBy(results, ({ recordedAt }) => {
				const start = new Date(recordedAt);
				start.setUTCHours(0, 0, 0, 0);
				start.setUTCDate(start.getUTCDate() - ((start.getUTCDay() + 6) % 7));
				return start.toISOString();
			});
			const assigned = course.reviews.filter(
				(review) =>
					review.createdAt >= from &&
					review.createdAt < to &&
					observed
						.get(review.id)
						?.some((row) => row.practice.workspacePracticeSlug === practice.slug) === true,
			);
			return {
				practiceId: practice.id,
				weeks: Array.from(weeks, ([start, items]) => ({
					start,
					met: items.filter((i) => i.outcome === "MET").length,
					notMet: items.filter((i) => i.outcome === "NOT_MET").length,
					doesNotApply: items.filter((i) => i.outcome === "DOES_NOT_APPLY").length,
					couldNotDetermine: items.filter((i) => i.outcome === "COULD_NOT_DETERMINE").length,
				})).sort((a, b) => a.start.localeCompare(b.start)),
				runs: practiceRuns(assigned, sizes),
				answered: 0,
				disagree: 0,
				doesNotFit: 0,
			};
		}),
	};
}

function reviewExamples(
	course: Pick<typeof orbitCourse, "reviews" | "observations">,
	entries: Practice[],
) {
	const reviews = new Map(course.reviews.map((review) => [review.id, review]));
	return course.observations.flatMap((observation) => {
		const review = reviews.get(observation.reviewId);
		const practice = entries.find(
			({ slug }) => slug === observation.practice.workspacePracticeSlug,
		);
		if (review === undefined || practice === undefined) {
			return [];
		}
		const problem: Wire<Problem> | undefined =
			observation.problem && practice.id === "214"
				? {
						id: observation.id,
						resultId: observation.id,
						key: null,
						position: 0,
						basis: null,
						severity: "MINOR",
						summary: observation.problem.summary,
						explanation: null,
						nextStep:
							"Run the import with the same file twice and say how many entries should appear.",
						citations: [
							{
								sourceKind: "DESCRIPTION",
								path: null,
								sourcePath: null,
								side: null,
								startLine: null,
								endLine: null,
								commit: null,
								verification: null,
								quote: "Updated the import handler and the data model.",
							},
						],
					}
				: undefined;
		const row = {
			id: observation.id,
			item: review.item,
			reviewId: review.id,
			practiceSlug: practice.slug,
			practiceName: observation.practice.name,
			outcome: observation.outcome,
			recordedAt: observation.recordedAt,
			currentness: "CURRENT",
			origin: review.origin,
			problems: problem ? [problem] : [],
			summary: observation.problem?.summary,
		} satisfies Wire<ResultList>;
		return [
			{
				row,
				personal: review.person.id === story.people.alex.id,
				detail: {
					...row,
					acceptedAt: observation.recordedAt,
					capturedAt: observation.recordedAt,
					coverage: null,
					endReason: null,
					endedAt: null,
					evidence: null,
					example: null,
					explanation: problem ? null : (observation.problem?.summary ?? null),
					feedback: [],
					itemVersion: review.id,
					markedIncorrectAt: observation.markedIncorrectAt,
					markedIncorrectReason: null,
					notRead: null,
					practiceVersionId: practice.currentVersion.id,
					practiceVersionNumber: practice.currentVersion.number,
					severity: null,
					summary: observation.problem?.summary ?? null,
					unverifiableReason: null,
				} satisfies Wire<ResultDetail>,
			},
		];
	});
}

const examplesByReview = reviewExamples(orbitCourse, practices).sort((a, b) =>
	b.row.recordedAt.localeCompare(a.row.recordedAt),
);

const personalResults = examplesByReview.filter((row) => row.personal);
const missing = () => HttpResponse.json({ status: 404, title: "Not found" }, { status: 404 });
const forbidden = () => HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 });

function seminarHandlers(admin: boolean, instanceAdmin: boolean) {
	const scope = `*/workspaces/${seminarCourse.slug}`;
	const practiceGroups = seminarCourse.groups.map((entry) => practiceGroup({ ...entry }));
	const entries = seminarCourse.practices.map((practice, index) =>
		mockPracticeOf({
			id: String(3001 + index),
			slug: practice.workspacePracticeSlug,
			kind: practice.itemKind,
			groupSlug: practice.group.slug,
			definition: courseDefinition(practice),
			feedbackMode: chosenFeedbackMode("ON_REQUEST"),
		}),
	);
	const seminarExamples = reviewExamples(seminarCourse, entries);
	const results = admin ? [] : seminarExamples.filter((row) => row.personal);
	const available = {
		slug: "published-decisions-name-the-alternatives",
		name: "Say what else you considered",
		kind: ITEM_KIND.document,
		availability: "AVAILABLE",
		groupSlug: practiceGroups[0]?.slug,
		groupName: practiceGroups[0]?.name,
		reviewedBy: definitionOf().reviewedBy,
	} satisfies CatalogPracticeSummary;
	const noTests = {
		content: [],
		page: 0,
		size: 20,
		totalPages: 0,
		totalElements: 0,
	} satisfies OffsetPageDtoPracticeTestSummary;
	const mode = {
		automatic: 0,
		automaticWorkCopyOff: 0,
		defaultMode: "ON_REQUEST",
		defaultModeChosen: true,
		defaultWorkCopyEnabled: false,
		off: 0,
		onRequest: entries.length,
	} satisfies FeedbackModeRollup;
	const grouping = {
		groups: practiceGroups.map((entry) => ({
			groupSlug: entry.slug,
			groupName: entry.name,
			groupIcon: entry.icon,
			groupColor: entry.color,
			split: emptySplit,
			yourBasis: null,
			yourStanding: null,
			practices: entries
				.filter(({ groupSlug }) => groupSlug === entry.slug)
				.map((practice) => ({
					practiceSlug: practice.slug,
					practiceName: practice.currentVersion.name ?? practice.slug,
					split: emptySplit,
					yourBasis: null,
					yourStanding: null,
				})),
		})),
		includesEarlierReviews: false,
		openFeedback: { yours: 0, middle: null },
	} satisfies PracticesAcrossWorkspace;
	const profile = {
		activeReview: null,
		changes: [],
		finishedWithoutObservations: null,
		latestReview: null,
		reviewReadiness: null,
		reviewedItems: [],
		window: { since: daysAgo(90), until: daysAgo(0) },
	} satisfies Wire<PracticeProfileOverview>;
	const allowAdmin = (data: Parameters<typeof HttpResponse.json>[0]) =>
		admin ? HttpResponse.json(data) : forbidden();
	return [
		http.get(`${scope}/practice-pages/admin`, () => allowAdmin(entries)),
		http.get(`${scope}/practice-pages/:practiceId/admin`, ({ params }) => {
			const practice = entries.find(({ id }) => id === params.practiceId);
			return practice ? allowAdmin(practice) : missing();
		}),
		http.get(`${scope}/practice-pages/:practiceId/files`, ({ params }) => {
			const practice = entries.find(({ id }) => id === params.practiceId);
			return practice
				? allowAdmin({ "practice.md": practice.currentVersion.definition?.criteria ?? "" })
				: missing();
		}),
		http.get(`${scope}/practice-pages`, () =>
			HttpResponse.json(
				entries.flatMap((practice) => memberPage(practice, practiceGroups)?.practice ?? []),
			),
		),
		http.get(`${scope}/practice-pages/:practiceId`, ({ params }) => {
			const practice = entries.find(({ id }) => id === params.practiceId);
			const page = practice && memberPage(practice, practiceGroups);
			return page ? HttpResponse.json(page) : missing();
		}),
		http.get(`${scope}/practices/results`, ({ request }) => {
			const slug = new URL(request.url).searchParams.get("practiceSlug");
			const content = results.flatMap(({ row }) => (row.practiceSlug === slug ? [row] : []));
			return HttpResponse.json({
				...noTests,
				content,
				totalPages: Number(content.length > 0),
				totalElements: content.length,
			});
		}),
		http.get(`${scope}/practices/results/:id`, ({ params }) => {
			const found = results.find(({ detail }) => detail.id === params.id);
			return found ? HttpResponse.json(found.detail) : missing();
		}),
		http.get(`${scope}/practices/workspace-overview`, () =>
			instanceAdmin ? forbidden() : HttpResponse.json(grouping),
		),
		http.get(`${scope}/practices/tiles`, ({ request }) => {
			const window = tileWindow.safeParse(new URL(request.url).searchParams.get("window"));
			const tiles = {
				window: window.success ? window.data : "DAYS_30",
				peopleWithAStandingInWindow: 0,
				yourPractices: 0,
				includesEarlierReviews: false,
				reviewedWork: { yours: new Set(results.map(({ row }) => row.item.id)).size, middle: null },
				practicesGoingWell: { yours: 0, middle: null },
				practicesNeedingAttention: { yours: 0, middle: null },
			} satisfies PracticesAcrossWorkspaceTiles;
			return instanceAdmin ? forbidden() : HttpResponse.json(tiles);
		}),
		http.get(`${scope}/practice-profile/overview`, () => HttpResponse.json(profile)),
		http.get(`${scope}/practices/feedback/practice-page`, () => HttpResponse.json([])),
		http.get(`${scope}/practices/standings`, () => HttpResponse.json([])),
		http.get(`${scope}/practice-groups`, () => allowAdmin(practiceGroups)),
		http.get(`${scope}/practices/releases`, () => allowAdmin([])),
		http.get(`${scope}/practice-drafts/proposals`, () => allowAdmin([])),
		http.get(`${scope}/practices/feedback-modes`, () => allowAdmin(mode)),
		http.get(`${scope}/practice-settings`, () =>
			allowAdmin(
				practiceSettings({
					defaultFeedbackMode: mode.defaultMode,
					defaultFeedbackModeOverride: mode.defaultMode,
				}),
			),
		),
		http.get(`${scope}/feedback-settings`, () =>
			allowAdmin({ deliveryStatus: "ACTIVE", etag: '"1"' } satisfies FeedbackSettings),
		),
		http.get(`${scope}/practices/definition-options`, () =>
			allowAdmin(mockPracticeDefinitionOptions),
		),
		http.get(`${scope}/practice-catalog/adoption`, () => allowAdmin([available])),
		http.get(`${scope}/practice-catalog/adoption/${available.slug}`, () =>
			allowAdmin({
				...adoption,
				slug: available.slug,
				definition: {
					...entries[0]?.currentVersion.definition,
					name: available.name,
				},
				group: entries[0] && {
					slug: available.groupSlug,
					disposition: "REUSE_EXISTING_GROUP",
					definition: practiceGroups[0],
				},
			}),
		),
		http.get(`${scope}/practices/reviews/by-practice`, ({ request }) =>
			allowAdmin(practiceActivity(request, seminarCourse, entries)),
		),
		reviewExampleHandler(scope, admin, seminarExamples),
		http.get(`${scope}/practices/:practiceSlug/workflow`, ({ params }) => {
			const practice = entries.find(({ slug }) => slug === params.practiceSlug);
			return practice ? allowAdmin(workflowOf(practice)) : missing();
		}),
		http.get(`${scope}/practices/:practiceSlug/versions`, ({ params }) => {
			const practice = entries.find(({ slug }) => slug === params.practiceSlug);
			return practice ? allowAdmin([versionInUse(practice)]) : missing();
		}),
		http.get(`${scope}/practice-trials`, () => allowAdmin(noTests)),
		http.get(`${scope}/practice-trials/cases`, () => allowAdmin(noTests)),
	];
}

export const handlers = (role: WorkspaceMembership["role"], instanceAdmin = false) => {
	const admin = instanceAdmin || role === "ADMIN" || role === "OWNER";
	const records = new Map(practices.map((practice) => [practice.slug, practice]));
	const candidates = new Map<string, PracticeVersion>();
	const all = () => [...records.values()];
	const workflow = (practice: Practice) => {
		const read = workflowOf(practice);
		const candidate = candidates.get(practice.slug);
		if (candidate === undefined) {
			return read;
		}
		return {
			...read,
			candidate,
			changedFields: [
				{
					field: "CRITERIA",
					before: practice.currentVersion.definition?.criteria ?? undefined,
					after: candidate.definition?.criteria ?? undefined,
				},
			],
			standardInstructions: candidate.definition?.criteria ?? undefined,
		};
	};
	return [
		...seminarHandlers(admin, instanceAdmin),
		...testHandlers(ws, admin),
		http.get(`${ws}/practice-pages/admin`, () => (admin ? HttpResponse.json(all()) : forbidden())),
		http.get(`${ws}/practice-pages/:practiceId/admin`, ({ params }) => {
			const practice = all().find(({ id }) => id === params.practiceId);
			return admin && practice ? HttpResponse.json(practice) : missing();
		}),
		http.get(`${ws}/practice-pages/:practiceId/files`, ({ params }) => {
			const practice = all().find(({ id }) => id === params.practiceId);
			return admin && practice
				? HttpResponse.json({
						"practice.md": practice.currentVersion.definition?.criteria ?? "",
					})
				: missing();
		}),
		http.get(`${ws}/practice-pages`, () =>
			HttpResponse.json(all().flatMap((practice) => memberPage(practice)?.practice ?? [])),
		),
		http.get(`${ws}/practice-pages/:practiceId`, ({ params }) => {
			const practice = all().find(({ id }) => id === params.practiceId);
			const page = practice && memberPage(practice);
			return page ? HttpResponse.json(page) : missing();
		}),
		http.get(`${ws}/practices/results`, ({ request }) => {
			if (instanceAdmin) {
				return missing();
			}
			const slug = new URL(request.url).searchParams.get("practiceSlug");
			const content = admin
				? []
				: personalResults.flatMap(({ row }) => (row.practiceSlug === slug ? [row] : []));
			return HttpResponse.json({
				content,
				page: 0,
				size: 25,
				totalElements: content.length,
				totalPages: content.length === 0 ? 0 : 1,
			});
		}),
		http.get(`${ws}/practices/results/:id`, ({ params }) => {
			const found = admin
				? undefined
				: personalResults.find(({ detail }) => detail.id === params.id);
			return found ? HttpResponse.json(found.detail) : missing();
		}),
		http.get(`${ws}/practices/workspace-overview`, () => HttpResponse.json(overview)),
		http.get(`${ws}/practice-groups`, () => (admin ? HttpResponse.json(groups) : forbidden())),
		http.get(`${ws}/practices/releases`, () =>
			admin ? HttpResponse.json([release]) : forbidden(),
		),
		http.post(`${ws}/practices/releases/:slug/preview`, ({ params }) =>
			admin && params.slug === release.practiceSlug ? HttpResponse.json(release) : missing(),
		),
		http.get(`${ws}/practices/:practiceSlug/workflow`, ({ params, request }) => {
			const practice = all().find(({ slug }) => slug === params.practiceSlug);
			if (!admin || !practice) {
				return missing();
			}
			const preview = workflow(practice);
			const versionId = new URL(request.url).searchParams.get("versionId");
			return versionId === null || preview.candidate?.id === versionId
				? HttpResponse.json(preview)
				: missing();
		}),
		http.get(`${ws}/practices/:practiceSlug/versions`, ({ params }) => {
			const practice = all().find(({ slug }) => slug === params.practiceSlug);
			if (!admin || !practice) {
				return missing();
			}
			const { current, candidate } = workflow(practice);
			return HttpResponse.json([candidate, current].filter((version) => version !== undefined));
		}),
		http.get(`${ws}/practices/tiles`, ({ request }) => {
			if (instanceAdmin) {
				return missing();
			}
			const window = tileWindow.safeParse(new URL(request.url).searchParams.get("window"));
			const tiles = {
				window: window.success ? window.data : "DAYS_30",
				peopleWithAStandingInWindow: orbitCourse.people.length - 1,
				yourPractices: 2,
				includesEarlierReviews: false,
				reviewedWork: { yours: 4, middle: { low: 2, high: 6 } },
				practicesGoingWell: { yours: 1, middle: null },
				practicesNeedingAttention: { yours: 1, middle: null },
			} satisfies PracticesAcrossWorkspaceTiles;
			return HttpResponse.json(tiles);
		}),
		http.get(`${ws}/practices/reviews/by-practice`, ({ request }) =>
			admin ? HttpResponse.json(practiceActivity(request, orbitCourse, all())) : forbidden(),
		),
		reviewExampleHandler(ws, admin, examplesByReview),
		http.get(`${ws}/practice-catalog/adoption`, () =>
			admin ? HttpResponse.json(catalog) : forbidden(),
		),
		http.get(`${ws}/practice-catalog/adoption/${ADOPTION_SLUG}`, () =>
			admin ? HttpResponse.json(adoption) : forbidden(),
		),
		http.put(`${ws}/practice-drafts/:slug`, async ({ params, request }) => {
			const slug = String(params.slug);
			const practice = records.get(slug);
			const answer = zSavePracticeDraftRequest.safeParse(await request.json());
			const source = practice?.currentVersion.definition;
			const status = practice && versionInUse(practice).status;
			if (
				!admin ||
				!practice ||
				!source ||
				!status ||
				!answer.success ||
				answer.data.instructions === undefined
			) {
				return missing();
			}
			const version: PracticeVersion = {
				...practice.currentVersion,
				id: `${practice.id}22`,
				number: practice.currentVersion.number + 1,
				definition: { ...source, criteria: answer.data.instructions },
				status: { ...status, state: "DRAFT", testState: "NOT_TESTED" },
				reviewChanged: true,
			};
			candidates.set(slug, version);
			const saved = {
				slug,
				name: source.name,
				kind: practice.kind,
				state: practice.state,
				current: false,
				versionId: version.id,
				versionNumber: version.number,
				warnings: [],
				etag: practice.etag,
			} satisfies PracticeDraft;
			return HttpResponse.json([saved]);
		}),
		http.post(`${ws}/practice-drafts/:slug/publish`, async ({ params, request }) => {
			const slug = String(params.slug);
			const candidate = candidates.get(slug);
			const answer = zPublishPracticeVersionsRequest.safeParse(await request.json());
			if (!admin || !candidate?.status || !answer.success) {
				return missing();
			}
			const published: PracticeVersion = {
				...candidate,
				status: { ...candidate.status, state: "PUBLISHED" },
			};
			candidates.set(slug, published);
			return HttpResponse.json([published]);
		}),
		http.post(`${ws}/practices/:slug/use`, async ({ params, request }) => {
			const slug = String(params.slug);
			const practice = records.get(slug);
			const candidate = candidates.get(slug) ?? (practice && workflow(practice).candidate);
			const answer = zUsePracticeVersionsRequest.safeParse(await request.json());
			if (!admin || !practice || !candidate?.status || !answer.success) {
				return missing();
			}
			const updated: Practice = {
				...practice,
				state: "ACTIVE",
				currentVersion: { ...candidate, status: { ...candidate.status, state: "IN_USE" } },
			};
			records.set(slug, updated);
			candidates.delete(slug);
			return HttpResponse.json([updated]);
		}),
		http.patch(`${ws}/practices/feedback-modes`, async ({ request }) => {
			const answer = zChangePracticeSendingRequest.safeParse(await request.json());
			if (!admin || !answer.success) {
				return forbidden();
			}
			for (const { practiceId, next } of answer.data.changes) {
				const current = all().find(({ id }) => id === practiceId);
				if (!current) {
					return missing();
				}
				const { mode, decided, workCopyEnabled } = next;
				const feedbackMode = mode == null ? inheritedFeedbackMode() : chosenFeedbackMode(mode);
				records.set(current.slug, {
					...current,
					sendingDecided: decided,
					feedbackMode: { ...feedbackMode, workCopyEnabled },
				});
			}
			return new HttpResponse(null, { status: 204 });
		}),
		http.patch(`${ws}/practices/:slug/feedback-mode`, async ({ params, request }) => {
			const slug = String(params.slug);
			const practice = records.get(slug);
			const answer = practiceMode.safeParse(await request.json());
			if (!admin || !practice || !answer.success) {
				return missing();
			}
			const updated = {
				...practice,
				sendingDecided: true,
				feedbackMode: chosenFeedbackMode(answer.data.feedbackMode ?? "AUTOMATIC"),
			};
			records.set(slug, updated);
			return HttpResponse.json(updated);
		}),
		http.get(`${ws}/practice-trials`, () => (admin ? HttpResponse.json(tests) : forbidden())),
	];
};

function reviewExampleHandler(
	scope: string,
	admin: boolean,
	reviewRows: ReturnType<typeof reviewExamples>,
) {
	return http.get(`${scope}/practices/reviews/results/:id`, ({ params }) => {
		const result = reviewRows.find(({ row }) => row.id === params.id);
		return admin && result
			? HttpResponse.json({
					...result.detail,
					marks: [],
					evidenceHidden: false,
					evidenceVersion: 1,
				} satisfies Wire<ReviewResultDetail>)
			: missing();
	});
}
function testHandlers(scope: string, admin: boolean) {
	const cases: Wire<SavedCase>[] = [
		{
			caseRef: "f17d663e-09db-4288-8521-5254942be051",
			practiceId: "219",
			itemId: "51",
			itemVersion: "984cd78",
			capturedAt: daysAgo(0),
			expiresAt: daysAgo(-14),
			limitations: [],
		},
		{
			caseRef: "f17d663e-09db-4288-8521-5254942be052",
			practiceId: "219",
			itemId: "52",
			itemVersion: "d543a2f",
			note: "Does the check name the expected result?",
			capturedAt: daysAgo(1),
			expiresAt: daysAgo(-14),
			limitations: [],
		},
	];
	const comparisons = new Map<string, Wire<PracticeComparison>>();
	const base = `${scope}/practice-trials`;
	const compare = `${base}/comparisons`;
	const trials = new Map<string, Wire<Trial>>();
	const steps = new Map<string, { step: ReturnType<typeof reviewStep>; summary: string }>();
	return [
		http.get(`${scope}/practices/items`, ({ request }) => {
			const query = new URL(request.url).searchParams;
			const size = Number(query.get("size") ?? 25);
			const page = Number(query.get("page") ?? 0);
			const kind = query.get("itemKind");
			const rows = orbitCourse.work
				.map((row) => row.item)
				.filter((item) => kind === null || item.kind === kind);
			return admin
				? HttpResponse.json({
						page,
						size,
						totalElements: rows.length,
						totalPages: Math.ceil(rows.length / size),
						content: rows.slice(page * size, (page + 1) * size),
					} satisfies Wire<OffsetPageDtoItemRef>)
				: forbidden();
		}),
		http.post(base, async ({ request }) => {
			const input = zStartTrialRequest.parse(await request.json());
			const practice = practices.find((entry) => entry.slug === input.practiceSlug);
			if (!admin || !practice) {
				return missing();
			}
			const { current, candidate } = workflowOf(practice);
			const target = [current, candidate].find((v) => v?.id === input.practiceVersionId);
			if (!target) {
				return missing();
			}
			const trial: Wire<Trial> = {
				practiceSlug: practice.slug,
				id: crypto.randomUUID(),
				practiceState: practice.state,
				currentVersion: current?.id === target.id,
				practiceVersionId: target.id,
				practiceVersionNumber: target.number,
				itemId: input.itemId ?? "54",
				createdAt: daysAgo(0),
				outcomeRemoved: false,
				status: "COMPLETE",
				outcome: {
					outcome: "MET",
					summary: "The check names the expected screen.",
					explanation: "The steps say how to open settings and where the focus moves.",
					citations: [
						{
							source: "Description",
							path: "Testing",
							startLine: 2,
							endLine: 2,
							quote: "Open Settings and press Tab. The focus moves to Language.",
						},
					],
					problems: [],
				},
			};
			trials.set(trial.id, trial);
			return HttpResponse.json(trial, { status: 202 });
		}),
		http.get(`${base}/cases`, () => (admin ? HttpResponse.json({ content: cases }) : forbidden())),
		http.post(`${base}/cases`, async ({ request }) => {
			const { trial, note } = zSaveCaseRequest.parse(await request.json());
			const practice = practices.find((entry) => entry.slug === trial.practiceSlug);
			if (!practice) {
				return missing();
			}
			const saved = {
				practiceId: practice.id,
				caseRef: crypto.randomUUID(),
				itemId: trial.itemId ?? "54",
				itemVersion: "fb94e70",
				note,
				capturedAt: daysAgo(0),
				expiresAt: daysAgo(-14),
				limitations: [],
			};
			if (!admin) {
				return forbidden();
			}
			cases.unshift(saved);
			return HttpResponse.json(saved);
		}),
		http.delete(`${base}/cases/:ref`, ({ params }) => {
			const index = cases.findIndex((row) => row.caseRef === params.ref);
			if (!admin || index === -1) {
				return missing();
			}
			cases.splice(index, 1);
			return new HttpResponse(null, { status: 204 });
		}),
		http.put(`${base}/cases/:ref/note`, async ({ params, request }) => {
			const saved = cases.find((row) => row.caseRef === params.ref);
			if (!admin || !saved) {
				return missing();
			}
			saved.note = zCaseNote.parse(await request.json()).note;
			return HttpResponse.json(saved);
		}),
		http.post(`${compare}/plan`, async ({ request }) => {
			const { practiceVersionIds } = zComparisonRequest.parse(await request.json());
			return admin
				? HttpResponse.json({
						currency: "USD",
						estimatedCost: 0.13 * practiceVersionIds.length,
						limitations: [],
						versions: practiceVersionIds.map((practiceVersionId) => ({
							practiceVersionId,
							model: "Review model",
							scope: "Pull request description",
						})),
					} satisfies ComparisonPlan)
				: forbidden();
		}),
		http.post(compare, async ({ request }) => {
			const { caseRef, practiceVersionIds } = zComparisonRequest.parse(await request.json());
			const saved = cases.find((row) => row.caseRef === caseRef);
			if (!admin || !saved) {
				return missing();
			}
			const comparisonId = crypto.randomUUID();
			const outcomes = practiceVersionIds.map((practiceVersionId, index) => ({
				practiceVersionId,
				reviewId: crypto.randomUUID(),
				state: "finished",
				model: "Review model",
				cost: 0.13,
				elapsedSeconds: 12,
				outcome: {
					outcome: index === 0 ? ("NOT_MET" as const) : ("MET" as const),
					summary:
						index === 0
							? "The check stops after the first step."
							: "The check names the expected screen.",
					explanation:
						index === 0
							? "The instructions do not name a browser."
							: "The same result is visible in each supported browser.",
					citations: [
						{
							source: "Description",
							path: "Testing",
							startLine: 2,
							endLine: 2,
							quote: "Open Settings and press Tab. The focus moves to Language.",
						},
					],
					problems: [],
				},
			}));
			for (const test of outcomes) {
				steps.set(test.reviewId, {
					step: reviewStep("answer", { id: crypto.randomUUID(), jobId: crypto.randomUUID() }),
					summary: test.outcome.summary,
				});
			}
			comparisons.set(comparisonId, {
				comparisonId,
				saved,
				startedAt: daysAgo(0),
				tests: outcomes,
			});
			return HttpResponse.json({ comparisonId, reviewIds: outcomes.map((test) => test.reviewId) });
		}),
		http.get(`${compare}/matrix`, ({ request }) => {
			if (!admin) {
				return forbidden();
			}
			const query = new URL(request.url).searchParams;
			const versions = query.getAll("practiceVersionIds").flatMap((value) => value.split(","));
			const selected = new Set(query.getAll("caseRefs").flatMap((value) => value.split(",")));
			const rows = cases
				.filter((row) => row.practiceId === query.get("practiceId") && selected.has(row.caseRef))
				.map(({ caseRef, itemId }) => ({
					caseRef,
					workTitle: itemId === "52" ? "Restore keyboard focus" : "Keep the selected unit",
					tests: versions.flatMap((id) =>
						[...comparisons.values()]
							.reverse()
							.filter((row) => row.saved.caseRef === caseRef)
							.flatMap((row) => row.tests)
							.filter((test) => test.practiceVersionId === id)
							.slice(0, 1),
					),
				}));
			return HttpResponse.json({
				rows,
				totals: versions.map((practiceVersionId) => ({ practiceVersionId })),
			} satisfies Wire<PracticeComparisonMatrix>);
		}),
		http.get(`${compare}/:id`, ({ params }) => {
			const result = comparisons.get(String(params.id));
			return admin && result ? HttpResponse.json(result) : missing();
		}),
		http.get(`${base}/:id`, ({ params }) => {
			const trial = trials.get(String(params.id));
			return admin && trial ? HttpResponse.json(trial) : missing();
		}),
		http.get(`${scope}/practices/reviews/:id/steps`, ({ params }) => {
			const result = steps.get(String(params.id));
			if (!admin || !result) {
				return;
			}
			return HttpResponse.json({
				reviewId: params.id,
				contentState: "SHOWN",
				steps: [result.step],
			});
		}),
		http.get(`${scope}/practices/reviews/:id/steps/:stepId`, ({ params }) => {
			const result = steps.get(String(params.id));
			if (!admin || !result || result.step.id !== params.stepId) {
				return;
			}
			return HttpResponse.json({
				step: result.step,
				output: { summary: result.summary },
				error: null,
				loopKey: null,
			});
		}),
	];
}
