import type {
	ItemEventOption,
	PracticeDefinition,
	PracticeDefinitionOptions,
	PracticeItemTypeOption,
	ReadSourceOption,
} from "@/api/types.gen";
import { definitionOf } from "@/mocks/fixtures/practice";

import type { WorkOption } from "@/domain/items/work-options";
import type { PracticeDefinitionValue } from "./PracticeDefinitionForm";

function readSource(
	source: string,
	label: string,
	citation?: ReadSourceOption["citation"],
): ReadSourceOption {
	return {
		source,
		label,
		needs: ["REQUIRED", "COMPLETE", "OPTIONAL"],
		citation: citation ?? { side: "FORBIDDEN", commit: "FORBIDDEN" },
	};
}

function event(
	name: string,
	label: string,
	recommended: boolean,
	raisedBy = ["GITHUB", "GITLAB"],
): ItemEventOption {
	return { name, label, recommended, connected: true, raisedBy };
}

const repositoryTree = readSource("scm.repository.tree", "Repository files and history", {
	side: "FORBIDDEN",
	commit: "OPTIONAL",
});

const pullRequestSources = [
	readSource("scm.pull-request.core", "Pull request details"),
	readSource("scm.pull-request.checks", "CI checks and merge status"),
	readSource("scm.pull-request.diff", "Code changes", {
		side: "REQUIRED",
		commit: "OPTIONAL",
	}),
	readSource("scm.pull-request.comments", "Inline review comments"),
	readSource("scm.review-threads", "Review threads and decisions"),
	readSource("scm.general-review-comments", "General review comments"),
	repositoryTree,
	readSource("scm.linked-work-items", "Linked work items"),
];

const applicabilitySources = [
	readSource("scm.review-threads", "Review threads"),
	readSource("scm.review-decision-bodies", "Review decision bodies"),
	readSource("scm.inline-review-comments", "Inline review comments"),
	readSource("scm.general-review-comments", "General review comments"),
];

export const mockPullRequestItemType = {
	kind: "change",
	label: "Pull request",
	events: [
		event("opened", "Opened", true),
		event("ready_for_review", "Marked ready for review", true),
		event("new_version", "New commits pushed", false),
		event("edited", "Description edited", false),
		event("merged", "Merged", false),
		event("closed", "Closed without merging", false),
	],
	aboutRoles: ["AUTHOR", "ASSIGNEE", "MERGER"],
	readSources: pullRequestSources,
	reviewOnStateDimensions: [
		{
			name: "draftStatus",
			label: "Draft status",
			values: [
				{ value: "DRAFT", label: "Draft" },
				{ value: "NOT_DRAFT", label: "Ready for review" },
			],
		},
	],
	applicabilityClauses: ["CHANGED_PATH", "DIFF_CONTAINS", "HAS_ITEMS", "MERGED"],
	applicabilitySources,
	feedbackOnWork: true,
} satisfies PracticeItemTypeOption;

export const mockPullRequestReviewItemType = {
	kind: "review",
	label: "Pull request review",
	events: [event("submitted", "Pull request review submitted", true)],
	aboutRoles: ["REVIEWER"],
	readSources: pullRequestSources,
	reviewOnStateDimensions: [],
	applicabilityClauses: ["HAS_ITEMS"],
	applicabilitySources,
	feedbackOnWork: false,
} satisfies PracticeItemTypeOption;

export const mergeRequestOption = {
	key: "gitlab.merge_request",
	statuses: [],
	provider: "GITLAB",
	kind: "gitlab.merge_request",
	practiceKind: mockPullRequestItemType.kind,
	group: "Code",
	name: { one: "merge request", many: "merge requests" },
	part: { one: "file", many: "files" },
	roles: mockPullRequestItemType.aboutRoles,
	events: mockPullRequestItemType.events.map(({ name, label }) => ({
		key: name,
		practiceEvent: name,
		label,
		versionScheme: "HEAD_COMMIT" as const,
	})),
	peopleRoles: [],
	onWork: [],
} satisfies WorkOption;

export const mockIssueItemType = {
	kind: "issue",
	label: "Issue",
	events: [
		event("opened", "Opened", true),
		event("new_version", "Details changed", true),
		event("closed", "Closed", false),
	],
	aboutRoles: ["AUTHOR", "ASSIGNEE"],
	readSources: [
		readSource("scm.issue.core", "Issue details"),
		readSource("scm.issue.comments", "Issue comments"),
	],
	reviewOnStateDimensions: [
		{
			name: "state",
			label: "State",
			values: [
				{ value: "OPEN", label: "Open" },
				{ value: "CLOSED", label: "Closed" },
			],
		},
	],
	applicabilityClauses: [],
	applicabilitySources: [],
	feedbackOnWork: false,
} satisfies PracticeItemTypeOption;

export const mockThreadItemType = {
	kind: "conversation",
	label: "Conversation",
	events: [event("settled", "Discussion settled", true, ["SLACK"])],
	aboutRoles: ["AUTHOR"],
	readSources: [readSource("slack.conversation.thread", "Slack thread")],
	reviewOnStateDimensions: [],
	applicabilityClauses: [],
	applicabilitySources: [],
	feedbackOnWork: false,
} satisfies PracticeItemTypeOption;

export const mockDocumentItemType = {
	kind: "document",
	label: "Document",
	events: [
		event("published", "Published", true, ["OUTLINE"]),
		event("new_version", "Content changed", true, ["OUTLINE"]),
		event("archived", "Archived", false, ["OUTLINE"]),
	],
	aboutRoles: ["AUTHOR"],
	readSources: [readSource("docs.document.core", "Document under review")],
	reviewOnStateDimensions: [],
	applicabilityClauses: [],
	applicabilitySources: [],
	feedbackOnWork: true,
} satisfies PracticeItemTypeOption;

export const mockDefinitionOptions = {
	itemTypes: [
		mockPullRequestItemType,
		mockPullRequestReviewItemType,
		mockIssueItemType,
		mockThreadItemType,
		mockDocumentItemType,
	],
} satisfies PracticeDefinitionOptions;

export function practiceValueOf(
	overrides: Partial<PracticeDefinition> = {},
): PracticeDefinitionValue {
	return {
		slug: "keep-the-change-reviewable",
		kind: "change",
		groupSlug: null,
		definition: definitionOf(overrides),
	};
}
