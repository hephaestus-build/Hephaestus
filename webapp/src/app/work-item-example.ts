import type { GitHubDetail, GitLabDetail } from "@/api/types.gen";
import type { Artwork } from "@/domain/integrations/contract/define-integration";
import { merge } from "@/domain/items/token-fixtures";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { boardPage } from "@/integrations/figma/components/work-fixtures";
import { ownBoard } from "@/integrations/figma/items/board/own-board";
import { adapter as github } from "@/integrations/github/artwork";
import { pullRequestDetail as pullDetail } from "@/integrations/github/components/work-fixtures";
import { adapter as gitlab } from "@/integrations/gitlab/artwork";
import { mergeRequestDetail as detail } from "@/integrations/gitlab/components/work-fixtures";
import { documentPage } from "@/integrations/outline/components/work-fixtures";
import { ownDocument } from "@/integrations/outline/items/document/own-document";
import { ownThread } from "@/integrations/slack/items/thread/own-thread";
import { threadPage } from "@/integrations/slack/items/thread/work-fixtures";
import { exampleReference } from "@/stories/integrations/test-data";
import { minutesBefore } from "@/stories/story-clock";

const asOf = minutesBefore(1);
const events = [
	{
		kind: "REVIEW_APPROVED",
		occurredAt: minutesBefore(11),
		actor: exampleReference({ ...merge.origin, kind: "person", id: "42", title: "Nia Vale" }),
		text: "I tried a reload with two waypoints. Both stayed on the map.",
	},
	{ kind: "PULL_REQUEST_OPENED", occurredAt: detail.work.createdAt },
];

function nativeChange(change: GitHubDetail | GitLabDetail, level: 2 | 3) {
	const { reference } = change.work;
	if (!isAvailableReference(reference)) {
		throw new Error("The example needs an available item.");
	}
	const response = {
		item: { id: "18", kind: reference.kind, reference },
		revision: change.headSha,
		asOf,
		history: events,
		relations: [],
	};
	const hub = reference.origin.provider === "GITHUB";
	const host: Artwork = hub ? github : gitlab;
	return host.workDetail?.(
		hub ? { ...response, github: change } : { ...response, gitlab: change },
		level,
	);
}

export const changeExample = { asOf, events, nativeChange, detail, pullDetail };
export const boardExample = { page: boardPage, detail: () => ownBoard(boardPage).detail(2) };
export const threadExample = { page: threadPage, detail: () => ownThread(threadPage).detail(2) };
export const documentExample = {
	page: documentPage,
	detail(text?: string) {
		const page =
			text === undefined
				? documentPage
				: { ...documentPage, document: { ...documentPage.document, text } };
		return ownDocument(page).detail(2);
	},
};
