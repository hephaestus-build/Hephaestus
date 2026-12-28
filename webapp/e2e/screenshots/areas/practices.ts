import { HttpResponse, http } from "msw";
import { z } from "zod";

import { daysAgo, story, WORKSPACE } from "#screenshot-story";
import type {
	CatalogPracticePreview,
	CatalogPracticeSummary,
	MemberPractice,
	Page,
	Practice,
	PracticeDraft,
	PracticeReleaseProposal,
	OffsetPageDtoPracticeTestSummary,
	PracticeVersion,
	PracticeWorkflow,
	PracticesAcrossWorkspace,
	PracticesAcrossWorkspaceTiles,
	ReviewOverview,
	WorkspaceMembership,
} from "@/api/types.gen";
import {
	zPublishPracticeVersionsRequest,
	zSavePracticeDraftRequest,
	zUsePracticeVersionsRequest,
} from "@/api/zod.gen";
import { practiceGroup, releaseProposal } from "@/areas/practices/admin/practices/fixtures";
import type { Wire } from "@/lib/dates";
import {
	catalogOrigin,
	chosenFeedbackMode,
	definitionOf,
	mockPracticeOf,
} from "@/mocks/fixtures/practice";

const ws = `*/workspaces/${WORKSPACE}`;
const group = practiceGroup({ slug: "review-ready-work", name: "Packaging work for review" });
const guidance = {
	whyItMatters: "Reviewers need a way to confirm that the change works.",
	whatGoodLooksLike: "Give reviewers the steps they need to check your change.",
	goingWell: null,
	guide: { markdown: "Add the commands you ran and say what a reviewer should see.", figures: {} },
	visual: null,
};
const verify = mockPracticeOf({
	id: "214",
	...story.feedback.verify.practice,
	definition: definitionOf({ name: story.feedback.verify.practice.name, guidance }),
	version: { number: 7 },
});
const waiting = mockPracticeOf({
	id: "219",
	...story.waitingUpdate,
	definition: definitionOf({
		name: story.waitingUpdate.name,
		criteria: "Explain why the change is needed.",
		guidance: { ...guidance, whatGoodLooksLike: "Name the change and explain why it is needed." },
	}),
	position: 1,
	version: { number: 7 },
	catalogOrigin: catalogOrigin(story.waitingUpdate.slug, "UPDATE_WAITING"),
});
const newPractice = {
	...mockPracticeOf({
		id: "223",
		...story.feedback.tests.practice,
		definition: definitionOf({
			name: story.feedback.tests.practice.name,
			guidance: { ...guidance, whatGoodLooksLike: "Test new behavior in the same change." },
		}),
		position: 2,
		feedbackMode: chosenFeedbackMode("OFF"),
	}),
	sendingDecided: false,
};
const stopped = mockPracticeOf({
	id: "226",
	slug: "link-the-reported-problem",
	definition: definitionOf({ name: "Link the reported problem" }),
	state: "STOPPED",
	position: 3,
});
const practices = [verify, waiting, newPractice, stopped];
const release = buildRelease(waiting);
const split = { people: 7, noneYet: null, parts: [] };
const overview = {
	groups: [
		{
			groupSlug: group.slug,
			groupName: group.name,
			groupIcon: group.icon,
			groupColor: group.color,
			practices: [verify, waiting].map((practice) => ({
				practiceSlug: practice.slug,
				practiceName: practice.currentVersion.name ?? practice.slug,
				split,
				yourBasis: null,
				yourStanding: null,
			})),
			split,
			yourBasis: null,
			yourStanding: null,
		},
	],
	includesEarlierReviews: false,
	openFeedback: { yours: 2, middle: null },
} satisfies PracticesAcrossWorkspace;
const tests = {
	content: [
		{ version: 7, status: "COMPLETED", costUsd: "0.042", createdAt: daysAgo(2) },
		{ version: 6, status: "CANCELLED", createdAt: daysAgo(10) },
	],
	page: 0,
	size: 25,
	totalPages: 1,
	totalElements: 1,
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

function memberPage(practice: Practice): Page | undefined {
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
		group,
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
const practiceMode = z.object({ feedbackMode: z.enum(["OFF", "AUTOMATIC"]).nullable() });

function reviewPeriod(request: Request): Wire<ReviewOverview> {
	const params = new URL(request.url).searchParams;
	const from = params.get("from") ?? daysAgo(7);
	const to = params.get("to") ?? daysAgo(0);
	const met = new Date(to).getTime() >= new Date(daysAgo(2)).getTime() ? 22 : 14;
	const results = { met, notMet: 6, doesNotApply: 0, couldNotDetermine: 5 };
	const feedback = {
		delivered: 8,
		withheld: 5,
		ready: 0,
		rejected: 0,
		failed: 0,
		replaced: 0,
		unconfirmed: 0,
	};
	return {
		from,
		to,
		bucket: "DAY",
		buckets: [],
		reviews: { cancelled: 0, complete: 36, failed: 0, partial: 0, queued: 0, running: 0 },
		results,
		feedback,
		resultsMarkedIncorrect: 5,
		practices: [verify, waiting].map((practice) => ({
			practiceSlug: practice.slug,
			practiceName: practice.currentVersion.name ?? practice.slug,
			group,
			results,
			feedback,
			resultsMarkedIncorrect: 5,
		})),
	};
}

const missing = () => HttpResponse.json({ status: 404, title: "Not found" }, { status: 404 });
const forbidden = () => HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 });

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
		http.get(`${ws}/practices/workspace-overview`, () => HttpResponse.json(overview)),
		http.get(`${ws}/practice-groups`, () => (admin ? HttpResponse.json([group]) : forbidden())),
		http.get(`${ws}/practices/releases`, () =>
			admin ? HttpResponse.json([release]) : forbidden(),
		),
		http.get(`${ws}/practices/:practiceSlug/workflow`, ({ params }) => {
			const practice = all().find(({ slug }) => slug === params.practiceSlug);
			return admin && practice ? HttpResponse.json(workflow(practice)) : missing();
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
				peopleWithAStandingInWindow: 7,
				yourPractices: 2,
				includesEarlierReviews: false,
				reviewedWork: { yours: 4, middle: { low: 2, high: 6 } },
				practicesGoingWell: { yours: 1, middle: null },
				practicesNeedingAttention: { yours: 1, middle: null },
			} satisfies PracticesAcrossWorkspaceTiles;
			return HttpResponse.json(tiles);
		}),
		http.get(`${ws}/practices/reviews/overview`, ({ request }) =>
			admin ? HttpResponse.json(reviewPeriod(request)) : forbidden(),
		),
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
