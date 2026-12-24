/**
 * Keeps one issue that says whether `main` is healthy or broken (docs/contributor/ci-cd.mdx § Main status).
 * `.github/workflows/main-status.yml` starts it when a run ends.
 *
 * It ignores the event that started it and reads everything from GitHub each time, so a lost event, two events at
 * once, or events in the wrong order end in the same text. The issue remembers only what it announced.
 */
import { requiredEnv } from "./lib/env.ts";
import { retryTransient } from "./lib/github.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { output } from "./lib/process.ts";
import { code, type Fault, type GitHub, readFaults, stamp } from "./lib/status-faults.ts";

/** GitHub refuses a text above 65,536 characters. */
const LISTED = 20;

/** The first line of the issue. Only the issue of the bot that starts with it is the one. */
export const MARKER = "<!-- hephaestus:main-status -->";
const MEMORY = "<!-- memory ";

/** Each fault that was open in the last pass, and whether the issue called the team for it. */
type Told = ReadonlyMap<string, boolean>;

/** Nothing before the first pass, and nothing when the memory is damaged. */
function readTold(body: string): Told | undefined {
	const text = body.slice(body.lastIndexOf(MEMORY) + MEMORY.length).split(" ", 1)[0] ?? "";
	try {
		return new Map(
			asArray(parseJson(Buffer.from(text, "base64").toString("utf8")), "memory").map((each) => {
				const { name, called } = asRecord(each, "fault");
				if (typeof called !== "boolean") {
					throw new TypeError("called is missing");
				}
				return [asString(name, "name"), called];
			}),
		);
	} catch {
		return undefined;
	}
}

const memoryOf = (told: Told): string =>
	Buffer.from(JSON.stringify([...told].map(([name, called]) => ({ name, called })))).toString(
		"base64",
	);

function titleOf(faults: readonly Fault[]) {
	if (faults.some(({ state }) => state === "main")) {
		return "Main is broken";
	}
	if (faults.some(({ state }) => state === "unknown")) {
		return "The state of main is unknown";
	}
	return faults.some(({ state }) => state === "drill")
		? "Drill: main is broken"
		: "Main is healthy";
}

const BROKEN =
	"Do not start new work on top of `main` until this is repaired. Open the link. If your change is the cause, repair it or revert it.";

const HEADINGS = [
	["main", "## `main` is broken"],
	["unknown", "## Not everything was read"],
	["drill", `## Drill: a broken \`main\` looks like this\n\n${BROKEN}`],
	["attention", "## Checks that need attention\n\nThey do not stop a merge."],
] as const;

const sections = (faults: readonly Fault[]): string[] => {
	const listed = HEADINGS.flatMap(([state]) => faults.filter((fault) => fault.state === state));
	const shown = new Set(listed.slice(0, LISTED));
	return [
		...HEADINGS.flatMap(([state, heading]) => {
			const texts = [...shown]
				.filter((fault) => fault.state === state)
				.map((fault) =>
					[
						`### ${code(fault.label ?? fault.name)}`,
						"",
						`- **What:** ${fault.what}`,
						...(fault.since === 0 ? [] : [`- **Since:** ${stamp(fault.since)}`]),
						...(fault.changes === undefined ? [] : [`- **First failed with:** ${fault.changes}`]),
						`- **Link:** ${fault.url}`,
					].join("\n"),
				);
			return texts.length === 0 ? [] : [heading, ...texts];
		}),
		...(listed.length > LISTED ? [`And ${listed.length - LISTED} more.`] : []),
	];
};

const ADVICE: Readonly<Record<ReturnType<typeof titleOf>, string>> = {
	"Main is broken": BROKEN,
	"Main is healthy":
		"The newest results of the pushes to `main`, the scheduled checks and the releases do not say that `main` is broken.",
	"The state of main is unknown":
		"This issue could not read everything, so it cannot say that `main` is healthy. Look at the newest runs before you start new work.",
	"Drill: main is broken":
		"Somebody tests this issue. `main` has no known fault, so go on with your work.",
};
const SCOPE =
	"This issue watches the pushes to `main`, the scheduled checks and the releases. It does not watch a job that runs only in merge groups: the pull request that left the queue shows that failure.";

function render(
	faults: readonly Fault[],
	told: Told | undefined,
	repository: string,
	now: number,
): string {
	const title = titleOf(faults);
	return [
		MARKER,
		`# ${title}`,
		`Checked at ${stamp(now)}. If this time is more than two hours ago, do not trust this text: [the writer](${repository}/actions/workflows/main-status.yml) is broken.`,
		ADVICE[title],
		SCOPE,
		...sections(faults),
		`---\n[What this issue says and how it is made](${repository}/blob/main/docs/contributor/ci-cd.mdx#main-status). Do not close it: closed does not mean healthy.`,
		...(told === undefined ? [] : [`${MEMORY}${memoryOf(told)} -->`]),
	].join("\n\n");
}

/** The text of a comment, or nothing when there is no reason to write one. */
function news(faults: readonly Fault[], started: readonly Fault[], ended: string[]) {
	const title = `**${titleOf(faults)}.**`;
	const ends = ended.map((name) => `${code(name)} is no longer reported.`);
	if (started.length === 0) {
		return ends.length === 0 ? undefined : [title, ...ends].join("\n\n");
	}
	return [
		`@hephaestus-build/maintainer ${title}`,
		...(started.some(({ state }) => state === "main") ? [BROKEN] : []),
		...ends,
		...sections(started),
	].join("\n\n");
}

/** What this pass remembers, and the comment if there is a reason to write one. */
function compare(faults: readonly Fault[], before: Told | undefined) {
	if (faults.some(({ state }) => state === "drill")) {
		return { after: before, comment: undefined };
	}
	const isPartial = faults.some(({ state }) => state === "unknown");
	const started = faults.filter(
		({ state, name, neverPassed }) =>
			before?.has(name) !== true &&
			// Without a memory, nobody knows whether a check failed before.
			(state === "main" || (before !== undefined && !isPartial && neverPassed !== true)),
	);
	if (isPartial && before === undefined && started.length === 0) {
		// The next pass is then still the first one, so what it reads for the first time calls nobody.
		return { after: undefined, comment: undefined };
	}
	const after: Told = new Map([
		// A pass that could not read everything ends no fault, and leaves a new one to the next pass.
		...(isPartial ? (before ?? []) : []),
		...faults.flatMap((fault) => {
			const called = before?.get(fault.name) ?? started.includes(fault);
			const isLeft = isPartial && before !== undefined && !called;
			return fault.state === "unknown" || isLeft ? [] : [[fault.name, called] as const];
		}),
	]);
	const ended = [...(before ?? [])].flatMap(([name, called]) =>
		called && !after.has(name) ? [name] : [],
	);
	return { after, comment: news(faults, started, ended) };
}

interface Issue {
	readonly number: number;
	readonly body: string;
}

const issueOf = (value: unknown): Issue & { isPull: boolean } => {
	const issue = asRecord(value, "issue");
	return {
		number: Number(issue.number),
		body: String(issue.body),
		isPull: issue.pull_request !== undefined,
	};
};

async function findIssue(github: GitHub): Promise<Issue | undefined> {
	// The newest edit comes first, and each pass edits this issue. So a person who closed it changes nothing.
	const query =
		"creator=github-actions%5Bbot%5D&state=all&sort=updated&direction=desc&per_page=100";
	for (let page = 1; ; page += 1) {
		const issues = asArray(await github.get(`issues?${query}&page=${page}`), "issues").map(issueOf);
		const found = issues.find(({ isPull, body }) => !isPull && body.startsWith(MARKER));
		if (found !== undefined || issues.length < 100) {
			return found;
		}
	}
}

/** Reads GitHub once and brings the issue in step with it. Returns the text of the issue. */
export async function updateStatus(
	github: GitHub,
	repository: string,
	now: number,
	drill = false,
): Promise<string> {
	const found = await findIssue(github);
	const before = readTold(found?.body ?? "");
	const read = await readFaults(github, repository, now, drill);
	// A drill never hides that `main` is broken or unknown.
	const isReal = read.some(({ state }) => state === "main" || state === "unknown");
	const faults = isReal ? read.filter(({ state }) => state !== "drill") : read;
	const { after, comment } = compare(faults, before);
	const show = async (told: Told | undefined, number?: number) => {
		const body = render(faults, told, repository, now);
		const [method, path] =
			number === undefined
				? (["POST", "issues"] as const)
				: (["PATCH", `issues/${number}`] as const);
		const answer = await github.send(method, path, {
			title: titleOf(faults),
			body,
			...(number === undefined ? {} : { state: "open" }),
		});
		return { body, number: number ?? issueOf(answer).number };
	};
	// The issue shows the faults before the comment, but it remembers them only after it. So a comment that fails
	// hides nothing, and the next pass repeats it.
	const shown = await show(comment === undefined ? after : before, found?.number);
	if (comment === undefined) {
		return shown.body;
	}
	// The one place that tells somebody. A webhook to an agent belongs here, with the same text.
	await github.send("POST", `issues/${shown.number}/comments`, { body: comment });
	const { body } = await show(after, shown.number);
	return body;
}

const once = async (args: string[], input?: object): Promise<unknown> =>
	parseJson(
		await output("gh", ["api", ...args, ...(input === undefined ? [] : ["--input", "-"])], {
			signal: AbortSignal.timeout(60_000),
			...(input === undefined ? {} : { input: JSON.stringify(input) }),
		}),
	);

/** GitHub through its CLI, which takes the token from the environment. */
export function githubCli(repository: string): GitHub {
	const root = `repos/${repository}`;
	return {
		get: async (path) => retryTransient(async () => once([`${root}/${path}`])),
		query: async (query, variables = {}) =>
			retryTransient(async () => once(["graphql"], { query, variables })),
		send: async (method, path, body) => {
			const send = async () => once(["--method", method, `${root}/${path}`], body);
			// GitHub can answer 502 to a POST that it did. A second one makes a second issue, but the next pass finds the first.
			return method === "POST" ? send() : retryTransient(send);
		},
	};
}

if (import.meta.main) {
	const name = requiredEnv(process.env, "GITHUB_REPOSITORY");
	const github = githubCli(name);
	const dryRun = process.argv.includes("--dry-run");
	const body = await updateStatus(
		dryRun
			? {
					...github,
					send: async (method, path, sent) => {
						console.log(`${method} ${path}\n${JSON.stringify(sent, undefined, 2)}\n`);
						return { number: 0 };
					},
				}
			: github,
		`${process.env.GITHUB_SERVER_URL ?? "https://github.com"}/${name}`,
		Date.now(),
		process.env.DRILL === "true",
	);
	console.log(body.split("\n").slice(1).join("\n"));
}
