import type { ActivityOutcome, WorkCheck } from "@/api/types.gen";

import { commitsOf, type WorldCommit } from "./world-code";
import { createRandom, type Random } from "./world-random";
import { need, type World, type WorldItem } from "./world-types";

/**
 * What Hephaestus answered about a change: one answer for each question that it asked. Students'
 * merge requests are reviewed most often, since the course asked for it.
 */
const QUESTIONS = [
	{
		question: "Does the change have one concern?",
		met: "One concern in a handful of files.",
		notMet:
			"The change mixes a refactoring of the export with the new filter. Two pull requests are easier to review.",
	},
	{
		question: "Does the description say why the change is needed?",
		met: "The description says what was wrong and why this fix.",
		notMet: "The description lists the files. It does not say which problem the change solves.",
	},
	{
		question: "Is the new behavior tested?",
		met: "The new branch has a test that fails without the fix.",
		notMet: "The new empty state has no test. A group without stations takes this path.",
	},
	{
		question: "Does each review thread have an answer?",
		met: "Each thread has an answer or a commit.",
		notMet: "Two threads of the first review have no answer.",
	},
	{
		question: "Does each commit say what it changes?",
		met: "Each commit says what it changes.",
		notMet: 'Four commits are named "fix" or "wip".',
	},
	{
		question: "Is the issue linked?",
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
interface WorldVersion {
	number: number;
	sha: string;
	at: Date;
}

/** Where an answer that was not met points to, and since when. The API has no read for this place yet. */
interface WorldPoint {
	checkId: string;
	question: string;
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

interface WorldPracticeReview {
	outcome: ActivityOutcome;
	checks: WorkCheck[];
	points: WorldPoint[];
	/** The commits of the change, the oldest first. The checks are those of the last one. */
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
	if (item.kind !== "github.pull_request" || !item.readable || item.authorId === undefined) {
		return false;
	}
	if (fixedFor(world, item) !== undefined || item.id === world.picks.hugePullRequest) {
		return true;
	}
	const author = world.people.find((person) => person.id === item.authorId);
	return author?.kind === "PERSON" && random.chance(item.tool === "GITLAB" ? 0.7 : 0.35);
}

type Said = Pick<WorkCheck, "status" | "answer" | "interpretation" | "inconclusiveReason">;
const YES: Said = { status: "ANSWERED", answer: "Yes", interpretation: "MET" };
const NO: Said = { status: "ANSWERED", answer: "No", interpretation: "NOT_MET" };

function saidOf(random: Random, fixed: boolean, index: number): Said {
	// The developer's own pull request has exactly one open point.
	if (fixed) {
		return index === 0 ? NO : YES;
	}
	return random.byRoll<Said>(
		[
			[0.6, YES],
			[0.82, NO],
			[0.94, { status: "NOT_APPLICABLE" }],
		],
		{ status: "INCONCLUSIVE", inconclusiveReason: "NOT_ENOUGH_EVIDENCE" },
	);
}

function explanationOf(
	said: Said,
	{ met, notMet }: (typeof QUESTIONS)[number],
	fixed: Fixed | undefined,
): string | undefined {
	if (said === NO) {
		return fixed?.explanation ?? notMet;
	}
	if (said === YES) {
		return met;
	}
	return said.status === "INCONCLUSIVE" ? "The diff was too large to read whole." : undefined;
}

/**
 * The practice review of a change, or nothing: most work was never reviewed by Hephaestus. Every
 * reader who may open the work reads the same checks about it. An answer about how somebody
 * worked is not on the work.
 */
export function practiceReview(world: World, item: WorldItem): WorldPracticeReview | undefined {
	const random = createRandom(world.seed).fork(`practice:${item.id}`);
	if (!isReviewed(world, item, random)) {
		return undefined;
	}
	const fixed = fixedFor(world, item);
	const first = fixed?.first ?? random.int(0, QUESTIONS.length - 1);
	const count = fixed === undefined ? random.int(2, 5) : 4;
	const commits = commitsOf(world, item);
	const last = need(commits.at(-1), "commit");
	const found = need(commits[(fixed?.firstSeenCommit ?? commits.length) - 1], "commit");
	const gitLab = item.tool === "GITLAB";
	const checks: WorkCheck[] = [];
	const points: WorldPoint[] = [];
	const counts: Record<string, number> = {};
	for (let index = 0; index < count; index += 1) {
		const asked = QUESTIONS[(first + index) % QUESTIONS.length] ?? QUESTIONS[0];
		const said = saidOf(random, fixed !== undefined, index);
		const checkId = uuid(random);
		const counted = said.interpretation ?? said.status;
		checks.push({
			checkId,
			question: asked.question,
			...said,
			explanation: explanationOf(said, asked, fixed),
		});
		counts[counted] = (counts[counted] ?? 0) + 1;
		if (said === NO) {
			points.push({
				checkId,
				question: asked.question,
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
	const author = world.people.find((person) => person.id === item.authorId);
	return {
		checks,
		points,
		commits,
		versions: gitLab
			? commits.map((commit, index) => ({ number: index + 1, sha: commit.sha, at: commit.at }))
			: undefined,
		outcome: {
			reviewId: uuid(random),
			aboutYou: [],
			checkIds: checks.map((result) => result.checkId),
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
