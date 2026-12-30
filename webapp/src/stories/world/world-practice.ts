import type { ActivityOutcome, ResultOutcome, WorkResult } from "@/api/types.gen";

import { commitsOf, type WorldCommit } from "./world-code";
import { createRandom, type Random } from "./world-random";
import { need, type World, type WorldItem } from "./world-types";

/**
 * What Hephaestus said about a change: one result for each practice that it checked. Students'
 * merge requests are reviewed most often, since the course asked for it.
 */
const PRACTICES = [
	{
		name: "Small, focused changes",
		met: "One concern in a handful of files.",
		notMet:
			"The change mixes a refactoring of the export with the new filter. Two pull requests are easier to review.",
	},
	{
		name: "Describe the why",
		met: "The description says what was wrong and why this fix.",
		notMet: "The description lists the files. It does not say which problem the change solves.",
	},
	{
		name: "Tests with the change",
		met: "The new branch has a test that fails without the fix.",
		notMet: "The new empty state has no test. A group without stations takes this path.",
	},
	{
		name: "Respond to review",
		met: "Each thread has an answer or a commit.",
		notMet: "Two threads of the first review have no answer.",
	},
	{
		name: "Meaningful commit messages",
		met: "Each commit says what it changes.",
		notMet: 'Four commits are named "fix" or "wip".',
	},
	{
		name: "Link the issue",
		met: "The pull request closes its issue.",
		notMet: "No issue is linked, and the title does not say where the request came from.",
	},
] as const;
const PATHS = [
	"src/ui/map/StationGroups.tsx",
	"src/ingest/batch_writer.py",
	"src/api/stations.ts",
	"src/export/csv_writer.py",
	"src/alerts/rules.ts",
] as const;

/** A version of a merge request in GitLab: one push. GitHub has commits and no versions. */
export interface WorldVersion {
	number: number;
	sha: string;
	at: Date;
}

/** Where a result that was not met points to, and since when. The API has no read for this place yet. */
export interface WorldPoint {
	resultId: string;
	practiceName: string;
	path: string;
	side: "LEFT" | "RIGHT";
	/** The line at the head. */
	line: number;
	/** The commit where Hephaestus found it first, and the head, where it still is. */
	firstSeenSha: string;
	stillInSha: string;
	/** Set when the line was elsewhere in an earlier commit. */
	movedFrom?: { sha: string; line: number };
	/** Only in GitLab: the version of the merge request where it was found first. */
	firstSeenVersion?: number;
	/** The comment thread of the tool on the same line, in `discussions.threads` of the detail. */
	threadId?: string;
}

export interface WorldPracticeReview {
	outcome: ActivityOutcome;
	results: WorkResult[];
	/** The results about the author's contribution. Empty for every reader but the author. */
	personalResultIds: string[];
	points: WorldPoint[];
	/** The commits of the change, the oldest first. The results are those of the last one. */
	commits: WorldCommit[];
	/** Only in GitLab: one version for each commit here. */
	versions?: WorldVersion[];
}

/** The pieces of work whose feedback a journey tells: one open point each, at a known place. */
interface Fixed {
	first: number;
	explanation?: string;
	path: string;
	line: number;
	/** The number of the commit where it was found first, counted from 1. */
	firstSeenCommit: number;
	lineBefore?: number;
}
export const MONDAY_POINT = { path: "src/ingest/batch_writer.py", line: 58, lineBefore: 44 };

function fixedFor(world: World, item: WorldItem): Fixed | undefined {
	if (item.id === world.picks.feedbackPullRequest) {
		return { first: 2, path: "src/ui/map/StationGroups.tsx", line: 44, firstSeenCommit: 1 };
	}
	if (item.id === world.picks.mondayPullRequest) {
		return {
			first: 2,
			explanation:
				"The writer now drops a reading that the batch already holds. No test sends the same reading twice in one batch.",
			path: MONDAY_POINT.path,
			line: MONDAY_POINT.line,
			firstSeenCommit: 2,
			lineBefore: MONDAY_POINT.lineBefore,
		};
	}
	return undefined;
}

function uuid(random: Random): string {
	const hex = (length: number) =>
		Array.from({ length }, () => random.int(0, 15).toString(16)).join("");
	return `${hex(8)}-${hex(4)}-4${hex(3)}-8${hex(3)}-${hex(12)}`;
}

function isReviewed(world: World, item: WorldItem, random: Random): boolean {
	if (item.kind !== "scm.pull_request" || !item.readable || item.authorId === undefined) {
		return false;
	}
	if (item.id === world.picks.mondaySecondPullRequest) {
		return false;
	}
	if (fixedFor(world, item) !== undefined || item.id === world.picks.hugePullRequest) {
		return true;
	}
	const author = world.people.find((person) => person.id === item.authorId);
	return author?.kind === "PERSON" && random.chance(item.tool === "GITLAB" ? 0.7 : 0.35);
}

function outcomeOf(random: Random, fixed: boolean, index: number): ResultOutcome {
	// The developer's own pull request has exactly one open point.
	if (fixed) {
		return index === 0 ? "NOT_MET" : "MET";
	}
	return random.byRoll<ResultOutcome>(
		[
			[0.6, "MET"],
			[0.82, "NOT_MET"],
			[0.94, "DOES_NOT_APPLY"],
		],
		"COULD_NOT_DETERMINE",
	);
}

const EXPLANATIONS: Record<
	ResultOutcome,
	(practice: (typeof PRACTICES)[number]) => string | undefined
> = {
	MET: (practice) => practice.met,
	NOT_MET: (practice) => practice.notMet,
	DOES_NOT_APPLY: () => undefined,
	COULD_NOT_DETERMINE: () => "The diff was too large to read whole.",
};

/** A result about the author's own contribution. Only the author reads it. */
function personalResult(world: World, item: WorldItem, readerId: number): WorkResult | undefined {
	const random = createRandom(world.seed).fork(`personal:${item.id}`);
	const told = fixedFor(world, item) !== undefined || random.chance(0.2);
	if (!told || readerId !== item.authorId) {
		return undefined;
	}
	return {
		resultId: uuid(random),
		practiceName: "Respond to review",
		outcome: "NOT_MET",
		explanation: "Two threads of the last review have no answer from you.",
	};
}

/**
 * The practice review of a change as one reader sees it, or nothing: most work was never reviewed
 * by Hephaestus. A result about the work is readable for whoever may open the work. A result about
 * the author's contribution (`personalResultIds`) is there only when the reader is the author.
 */
export function practiceReview(
	world: World,
	item: WorldItem,
	reader?: number,
): WorldPracticeReview | undefined {
	// A visitor reads no practice result.
	if (world.viewer.kind === "VISITOR") {
		return undefined;
	}
	const readerId = reader ?? world.viewer.personId;
	const random = createRandom(world.seed).fork(`practice:${item.id}`);
	if (!isReviewed(world, item, random)) {
		return undefined;
	}
	const fixed = fixedFor(world, item);
	const first = fixed?.first ?? random.int(0, PRACTICES.length - 1);
	const count = fixed === undefined ? random.int(2, 5) : 4;
	const commits = commitsOf(world, item);
	const last = need(commits.at(-1), "commit");
	const found = need(commits[(fixed?.firstSeenCommit ?? commits.length) - 1], "commit");
	const gitLab = item.tool === "GITLAB";
	const results: WorkResult[] = [];
	const points: WorldPoint[] = [];
	const counts: Record<string, number> = {};
	for (let index = 0; index < count; index += 1) {
		const practice = PRACTICES[(first + index) % PRACTICES.length] ?? PRACTICES[0];
		const outcome = outcomeOf(random, fixed !== undefined, index);
		const resultId = uuid(random);
		const explanation = EXPLANATIONS[outcome](practice);
		results.push({
			resultId,
			practiceName: practice.name,
			outcome,
			explanation: outcome === "NOT_MET" ? (fixed?.explanation ?? explanation) : explanation,
		});
		counts[outcome] = (counts[outcome] ?? 0) + 1;
		if (outcome === "NOT_MET") {
			points.push({
				resultId,
				practiceName: practice.name,
				path: fixed?.path ?? random.pick(PATHS),
				side: "RIGHT",
				line: fixed?.line ?? random.int(3, 380),
				firstSeenSha: found.sha,
				stillInSha: last.sha,
				movedFrom:
					fixed?.lineBefore === undefined ? undefined : { sha: found.sha, line: fixed.lineBefore },
				firstSeenVersion: gitLab ? commits.indexOf(found) + 1 : undefined,
				threadId: fixed?.lineBefore === undefined ? undefined : `${item.id}-t1`,
			});
		}
	}
	const personal = personalResult(world, item, readerId);
	if (personal !== undefined) {
		results.push(personal);
		counts.NOT_MET = (counts.NOT_MET ?? 0) + 1;
	}
	const author = world.people.find((person) => person.id === item.authorId);
	return {
		results,
		personalResultIds: personal === undefined ? [] : [personal.resultId],
		points,
		commits,
		versions: gitLab
			? commits.map((commit, index) => ({ number: index + 1, sha: commit.sha, at: commit.at }))
			: undefined,
		outcome: {
			reviewId: uuid(random),
			resultIds: results.map((result) => result.resultId),
			counts,
			recordedAt: new Date(
				Math.min(world.now.getTime(), last.at.getTime() + random.int(6, 50) * 60_000),
			),
			reviewedPerson:
				author === undefined
					? undefined
					: {
							id: String(author.id),
							displayName: author.name ?? Object.values(author.handles)[0] ?? "",
						},
		},
	};
}
