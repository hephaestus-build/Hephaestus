import { HttpResponse, http } from "msw";

import { daysAgo, story, WORKSPACE } from "#screenshot-story";
import type {
	MemberPractice,
	Page,
	Practice,
	PracticeReleaseProposal,
	PracticeTests,
	PracticeVersion,
	PracticeWorkflow,
	PracticesAcrossWorkspace,
	WorkspaceMembership,
} from "@/api/types.gen";
import { practiceGroup, releaseProposal } from "@/areas/practices/admin/practices/fixtures";
import type { Wire } from "@/lib/dates";
import { catalogOrigin, chosenFeedbackMode, definitionOf, mockPracticeOf } from "@/mocks/fixtures/practice";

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
	id: "214", ...story.feedback.verify.practice,
	definition: definitionOf({ name: story.feedback.verify.practice.name, guidance }),
	version: { number: 7 },
});
const waiting = mockPracticeOf({
	id: "219", ...story.waitingUpdate,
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
		id: "223", ...story.feedback.tests.practice,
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
	id: "226", slug: "link-the-reported-problem",
	definition: definitionOf({ name: "Link the reported problem" }),
	state: "STOPPED",
	position: 3,
});
const practices = [verify, waiting, newPractice, stopped];
const release = buildRelease(waiting);
const split = { people: 7, noneYet: null, parts: [] };
const overview = {
	groups: [{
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
	}],
	includesEarlierReviews: false,
	openFeedback: { yours: 2, middle: null },
} satisfies PracticesAcrossWorkspace;
const tests = {
	content: [
		{ version: 7, status: "COMPLETED", costUsd: "0.042", createdAt: daysAgo(2) },
		{ version: 6, status: "CANCELLED", createdAt: daysAgo(10) },
	],
	hasNext: false,
} satisfies Wire<PracticeTests>;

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
		fields: [{ field: "CRITERIA", changedLocally: false, offeredChanged: true, conflict: false, suggestion: "OFFERED" }],
	});
}

function memberPage(practice: Practice): Page | undefined {
	const definition = practice.currentVersion.definition;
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
		status: { needsExpectation: false, removed: false, state: "IN_USE", testState: "TESTED", workflow: { kind: "STANDARD", itemKind: practice.kind } },
	};
}

function workflowOf(practice: Practice): PracticeWorkflow {
	const current = versionInUse(practice);
	const changed = practice.slug === waiting.slug;
	const candidate: PracticeVersion | undefined = changed && current.status ? {
		...current,
		id: "21902",
		number: current.number + 1,
		status: { ...current.status, state: "PUBLISHED" },
	} : undefined;
	return {
		practiceSlug: practice.slug,
		practiceState: practice.state,
		expectedVersionId: current.id,
		current,
		candidate,
		choices: [],
		changedFields: changed ? [{ field: "CRITERIA", before: current.definition?.criteria ?? undefined, after: release.offered.criteria ?? undefined }] : [],
		standardInstructions: current.definition?.criteria ?? undefined,
		targets: [{ practiceSlug: practice.slug, name: current.name ?? practice.slug, expectedVersionId: current.id, needsExpectation: false, testState: "TESTED" }],
	};
}

const missing = () => HttpResponse.json({ status: 404, title: "Not found" }, { status: 404 });
const forbidden = () => HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 });

export const handlers = (role: WorkspaceMembership["role"], instanceAdmin = false) => {
	const admin = instanceAdmin || role === "ADMIN" || role === "OWNER";
	return [
		http.get(`${ws}/practice-pages/admin`, () => admin ? HttpResponse.json(practices) : forbidden()),
		http.get(`${ws}/practice-pages/:practiceId/admin`, ({ params }) => {
			const practice = practices.find(({ id }) => id === params.practiceId);
			return admin && practice ? HttpResponse.json(practice) : missing();
		}),
		http.get(`${ws}/practice-pages/:practiceId/files`, ({ params }) => {
			const practice = practices.find(({ id }) => id === params.practiceId);
			return admin && practice ? HttpResponse.json({
				"practice.md": practice.currentVersion.definition?.criteria ?? "",
			}) : missing();
		}),
		http.get(`${ws}/practice-pages`, () =>
			HttpResponse.json(practices.flatMap((practice) => memberPage(practice)?.practice ?? [])),
		),
		http.get(`${ws}/practice-pages/:practiceId`, ({ params }) => {
			const practice = practices.find(({ id }) => id === params.practiceId);
			const page = practice && memberPage(practice);
			return page ? HttpResponse.json(page) : missing();
		}),
		http.get(`${ws}/practices/workspace-overview`, () => HttpResponse.json(overview)),
		http.get(`${ws}/practice-groups`, () => admin ? HttpResponse.json([group]) : forbidden()),
		http.get(`${ws}/practices/releases`, () => admin ? HttpResponse.json([release]) : forbidden()),
		http.get(`${ws}/practices/:practiceSlug/workflow`, ({ params }) => {
			const practice = practices.find(({ slug }) => slug === params.practiceSlug);
			return admin && practice ? HttpResponse.json(workflowOf(practice)) : missing();
		}),
		http.get(`${ws}/practices/:practiceSlug/versions`, ({ params }) => {
			const practice = practices.find(({ slug }) => slug === params.practiceSlug);
			if (!admin || !practice) {
				return missing();
			}
			const { current, candidate } = workflowOf(practice);
			return HttpResponse.json([candidate, current].filter((version) => version !== undefined));
		}),
		http.get(`${ws}/practice-trials`, () => admin ? HttpResponse.json(tests) : forbidden()),
	];
};
