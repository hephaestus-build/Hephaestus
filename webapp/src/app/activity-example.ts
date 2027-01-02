import { subDays } from "date-fns";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";

import type { RepositoryInfo, UserInfo, WorkItem } from "@/api/types.gen";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import type { ActivityPreset } from "@/modules/context/queries/activity/activity-period";
import { ACTIVITY_RANGE_DEFS } from "@/modules/context/queries/activity/activity-range";

import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, STORY_NOW } from "@/stories/story-clock";

/** No avatar address, so a story never waits on the network and shows the initials. */
function user(id: number, login: string, name: string) {
	return {
		id,
		login,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "person",
			id: String(id),
			title: name,
			nativeLabel: login,
			url: `https://github.com/${login}`,
		}),
	} satisfies UserInfo;
}

export const ada = user(1, "ada", "Ada Lovelace");
export const bob = user(2, "bob", "Bob Brenner");

const hephaestusRepo = {
	id: 10,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "github.repository",
		id: "10",
		nativeLabel: "hephaestus-build/Hephaestus",
		path: "hephaestus-build/Hephaestus",
		url: "https://github.com/hephaestus-build/Hephaestus",
	}),
} satisfies RepositoryInfo;

function githubWorkReference(
	id: number,
	number: number,
	title: string,
	repository: RepositoryInfo,
	overrides: Partial<WorkItem>,
) {
	const place = repository.reference;
	if (!isVisibleReference(place) || place.url === undefined) {
		throw new Error("Missing story repository");
	}
	const code = overrides.state ?? "OPEN";
	return exampleReference({
		provider: "GITHUB",
		kind: "github.pull_request",
		id: String(id),
		nativeLabel: `#${number}`,
		title,
		place,
		url: `${place.url}/pull/${number}`,
		state: { code, name: code.charAt(0) + code.slice(1).toLowerCase() },
		traits: overrides.isDraft === true ? [{ code: "DRAFT", name: "Draft" }] : [],
	});
}

function pullRequest(
	id: number,
	number: number,
	title: string,
	overrides: Partial<WorkItem> = {},
): WorkItem {
	const repository = overrides.repository ?? hephaestusRepo;
	return {
		id,
		type: "PULL_REQUEST",
		reference: githubWorkReference(id, number, title, repository, overrides),
		state: "OPEN",
		isDraft: false,
		repository,
		author: ada,
		createdAt: daysBefore(3),
		updatedAt: hoursBefore(2),
		...overrides,
	};
}

export const mergedPullRequest = pullRequest(
	105,
	2294,
	"Show the review decision beside the reviewers",
	{
		state: "MERGED",
	},
);

type StoryPreset = ActivityPreset;

/** The span a preset counts, ending at the story's clock, as the server reads it. */
export function spanOf(preset: StoryPreset): DateSpan {
	return {
		from: subDays(STORY_NOW, ACTIVITY_RANGE_DEFS[preset].days),
		to: new Date(STORY_NOW),
	};
}
