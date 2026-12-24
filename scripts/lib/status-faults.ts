/** What GitHub says now about the pushes to `main` and the other checks, for `scripts/main-status.ts`. */
import { asArray, asRecord, asString, isRecord } from "./json.ts";

export interface GitHub {
	get: (path: string) => Promise<unknown>;
	query: (query: string, variables?: object) => Promise<unknown>;
	send: (method: "POST" | "PATCH", path: string, body: object) => Promise<unknown>;
}

export interface Check {
	/** A failure says that `main` itself is broken, and not only that this check needs attention. */
	readonly state?: "main";
	/** A run must have reported in this time: the schedule, plus the longest delay of GitHub and the run. */
	readonly hours?: number;
	/** It promotes to these environments, and each one counts by its newest deployment. */
	readonly environments?: readonly string[];
	/** Many of its runs say nothing about `main`, so its newest ones can hold no result. */
	readonly crowded?: true;
}

/** Each workflow outside CI/CD that reports to the issue. main-status.test.ts compares it with the schedules. */
export const CHECKS: Readonly<Record<string, Check>> = {
	"kubernetes-nightly.yml": { state: "main", hours: 30 },
	"story-plays-nightly.yml": { state: "main", hours: 30 },
	"extension-provider-slots.yml": { state: "main", hours: 30 },
	"release-upgrade.yml": { state: "main", hours: 192 },
	"ci-server-clean-reference.yml": { state: "main", hours: 192 },
	"cache-gradle.yml": { hours: 30 },
	"cache-images.yml": { hours: 30 },
	"mirror-ci-tools.yml": { hours: 192 },
	"rescan-images.yml": { hours: 30 },
	"jvm-watch.yml": { hours: 4 },
	"scorecard.yml": { hours: 192 },
	"scorecard-ratchet.yml": { hours: 192 },
	"watch-hosts.yml": { hours: 3 },
	"duplication-report.yml": { hours: 192 },
	"flake-report.yml": { hours: 192 },
	"ci-profile.yml": { hours: 192 },
	"practice-guidance-links.yml": { hours: 192, crowded: true },
	"delivery-metrics.yml": { hours: 192 },
	"release.yml": { crowded: true },
	"promote.yml": { environments: ["Staging", "Production"] },
};

export interface Fault {
	/** `attention` stops nobody who merges, and `unknown` means that GitHub did not show everything. */
	readonly state: "main" | "unknown" | "drill" | "attention";
	/** The job, or the file of the check. It identifies the fault from one pass to the next. */
	readonly name: string;
	/** The name of the check for people. It decides nothing. */
	readonly label?: string;
	/** Whether the check has no pass that GitHub shows. Then its failure is not news. */
	readonly neverPassed?: boolean;
	readonly what: string;
	/** When its oldest failed run began, or 0 when nobody knows. */
	readonly since: number;
	readonly url: string;
	/** The changes of the push with which the job first failed. */
	readonly changes?: string;
}

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
/** An older failure of a push or a release is not read. */
const HORIZON = 14 * DAY;
const PAGE = 100;
/** GitHub lists no more rows than this, and the page after them is empty. */
const MOST = 1000;
/** The merge queue pushes four changes at most. */
const CHANGES = 10;
/** GraphQL stops after ten seconds, and the jobs of so many runs take two. */
const RUNS_IN_A_QUERY = 50;
/** These jobs fail because another job failed. */
const AGGREGATE = /^(?:CI Status Gate$|Report )/u;
const FAILURES = ["FAILURE", "TIMED_OUT", "STARTUP_FAILURE"];
/** A manual run with other inputs has this at the end of its title. It proves nothing about `main`. */
const OTHER_INPUTS = " with other inputs";
/** The name of the fault when a push fails and no job of it did, for example when the gate misses a stage. */
const WHOLE_RUN = "CI/CD";
const FAILS = "This job fails on `main`.";

export const stamp = (at: number): string =>
	`${new Date(at).toISOString().slice(0, 16).replace("T", " ")} UTC`;

/** Foreign text as inline code. Without control characters and backticks, Markdown and mentions have no effect. */
export const code = (text: string): string => {
	const line = text
		.replaceAll(/[\p{C}\s]+/gu, " ")
		.replaceAll("`", "'")
		.trim();
	return `\`${line === "" ? "(no name)" : line.slice(0, 120)}\``;
};

const time = (value: unknown, label: string): number => {
	const at = Date.parse(asString(value, label));
	if (Number.isNaN(at)) {
		throw new TypeError(`${label} is not a time`);
	}
	return at;
};
const recordsOf = (value: unknown, label: string): Record<string, unknown>[] =>
	asArray(value, label).map((each) => asRecord(each, label));
const nodesOf = (value: unknown): Record<string, unknown>[] =>
	recordsOf(asRecord(value, "connection").nodes, "nodes");

/** A run as GitHub lists it, with the conclusion of its newest attempt. */
interface Listed {
	readonly suite: string;
	readonly event: string;
	readonly title: string;
	readonly branch: string;
	readonly conclusion: string;
	readonly attempt: number;
	readonly at: number;
	readonly url: string;
}

interface Job {
	readonly name: string;
	readonly failed: boolean;
	readonly url: string;
}

/** One attempt of a run. It neither passed nor failed while it runs, or when somebody cancelled it. */
interface Attempt {
	readonly passed: boolean;
	readonly failed: boolean;
	readonly event: string;
	readonly at: number;
	readonly url: string;
	/** The jobs that passed or failed. */
	readonly jobs: readonly Job[];
}

/** What one attempt says about one job or one check. */
interface Result {
	readonly failed: boolean;
	readonly what: string;
	readonly at: number;
	readonly url: string;
}

const listed = (run: Record<string, unknown>): Listed => ({
	suite: asString(run.check_suite_node_id, "check_suite_node_id"),
	event: asString(run.event, "event"),
	title: String(run.display_title),
	branch: String(run.head_branch),
	conclusion: String(run.conclusion).toUpperCase(),
	attempt: Number(run.run_attempt),
	at: time(run.created_at, "created_at"),
	url: asString(run.html_url, "html_url"),
});

/** All rows of a listing of GitHub, the newest first. */
async function readAll(
	github: GitHub,
	path: string,
	key: string,
): Promise<Record<string, unknown>[]> {
	const rows: Record<string, unknown>[] = [];
	for (let page = 1; rows.length === (page - 1) * PAGE; page += 1) {
		const answer = asRecord(await github.get(`${path}per_page=${PAGE}&page=${page}`), "listing");
		rows.push(...recordsOf(answer[key], key));
	}
	return rows;
}

/** The faults that a read finds, or one that says that the read failed. */
async function orUnknown(
	name: string,
	url: string,
	read: () => Promise<Fault[]>,
): Promise<Fault[]> {
	try {
		return await read();
	} catch (error) {
		console.error(`Could not read ${name}: ${code(String(error))}`);
		const what = "This issue could not read this, so a failure can be missing here.";
		return [{ state: "unknown", name, what, since: 0, url }];
	}
}

/** GitHub ends a listing without a word, so a full one can hide a failure. Then nobody may call `main` healthy. */
const unread = (rows: readonly unknown[], name: string, since: number, url: string): Fault[] =>
	rows.length < MOST
		? []
		: [
				{
					state: "unknown",
					name,
					what: `GitHub lists only ${MOST} runs of them, so a failure can be missing here.`,
					since,
					url,
				},
			];

const passes = (conclusion: string): boolean => conclusion === "SUCCESS";
const fails = (conclusion: string): boolean => FAILURES.includes(conclusion);

function jobOf(name: unknown, result: unknown, link: unknown): Job[] {
	const conclusion = String(result).toUpperCase();
	const job = { name: asString(name, "name"), failed: fails(conclusion), url: String(link) };
	// A report can add its own check to the run, and that is no job.
	return (job.failed || passes(conclusion)) &&
		!AGGREGATE.test(job.name) &&
		/\/job\/\d+$/u.test(job.url)
		? [job]
		: [];
}

/** The attempts of a run that somebody started again. A new attempt says nothing before it passed or failed. */
async function attemptsOf(github: GitHub, run: Listed): Promise<Attempt[]> {
	const attempts: Attempt[] = [];
	for (let number = run.attempt; number > 0; number -= 1) {
		const path = `actions/runs/${run.url.replace(/^.*\//u, "")}/attempts/${number}`;
		const attempt = asRecord(await github.get(path), "attempt");
		const conclusion = String(attempt.conclusion).toUpperCase();
		if (number > 1 && !passes(conclusion) && !fails(conclusion)) {
			continue;
		}
		const jobs = await readAll(github, `${path}/jobs?`, "jobs");
		attempts.push({
			passed: passes(conclusion),
			failed: fails(conclusion),
			event: run.event,
			at: time(attempt.run_started_at, "run_started_at"),
			url: run.url,
			jobs: jobs.flatMap((job) => jobOf(job.name, job.conclusion, job.html_url)),
		});
	}
	return attempts;
}

/** The attempts of the runs with their jobs, in the order of the runs, and the newest attempt of a run first. */
async function readRuns(github: GitHub, runs: readonly Listed[]): Promise<Attempt[]> {
	const query = `query ($suites: [ID!]!) { nodes(ids: $suites) { ... on CheckSuite {
		checkRuns(first: ${PAGE}, filterBy: { checkType: LATEST, conclusions: [SUCCESS, ${FAILURES.join(", ")}] }) {
			nodes { name conclusion detailsUrl } } } } }`;
	const attempts: Attempt[] = [];
	for (let from = 0; from < runs.length; from += RUNS_IN_A_QUERY) {
		const batch = runs.slice(from, from + RUNS_IN_A_QUERY);
		const suites = batch.map(({ suite }) => suite);
		const answer = asRecord(await github.query(query, { suites }), "answer");
		const nodes = asArray(asRecord(answer.data, "data").nodes, "nodes");
		for (const [index, run] of batch.entries()) {
			const jobs = nodesOf(asRecord(nodes[index], "suite").checkRuns);
			// A new attempt can pass and skip the job that failed before. The other listing also has more than a page.
			if (run.attempt > 1 || jobs.length === PAGE) {
				attempts.push(...(await attemptsOf(github, run)));
				continue;
			}
			attempts.push({
				passed: passes(run.conclusion),
				failed: fails(run.conclusion),
				event: run.event,
				at: run.at,
				url: run.url,
				jobs: jobs.flatMap((job) => jobOf(job.name, job.conclusion, job.detailsUrl)),
			});
		}
	}
	return attempts;
}

/** The fault of a job or a check that failed and did not pass since, with its first failure. The newest result comes first. */
function faultOf(
	state: Fault["state"],
	name: string,
	results: readonly Result[],
): (Fault & { first: string })[] {
	const pass = results.findIndex(({ failed }) => !failed);
	const open = pass === -1 ? results : results.slice(0, pass);
	const [newest] = open;
	const first = open.toSorted((a, b) => b.at - a.at).at(-1);
	if (newest === undefined || first === undefined) {
		return [];
	}
	const { what, url } = newest;
	return [{ state, name, what, since: first.at, url, first: first.url }];
}

/** The titles of the changes in a push. A push without a run of its own counts to the next one. */
async function changesOf(
	github: GitHub,
	head: string,
	before: string | undefined,
): Promise<string> {
	let commits: Record<string, unknown>[];
	try {
		commits = recordsOf(await github.get(`commits?sha=${head}&per_page=${CHANGES}`), "commits");
	} catch (error) {
		// The failure is certain, also without them.
		console.error(`Could not read the changes: ${code(String(error))}`);
		return "This issue could not read the changes.";
	}
	const end = commits.findIndex(({ sha }) => sha === before);
	const titles = (end === -1 ? commits : commits.slice(0, end)).map(({ commit }) =>
		code(asString(asRecord(commit, "commit").message, "message").split("\n", 1)[0] ?? ""),
	);
	const causes = end === -1 ? "One of these or an older change" : "One of these changes";
	return `${titles.join(", ")}${titles.length === 1 ? "" : `. ${causes} can be the cause.`}`;
}

/** The faults of CI/CD on the pushes to `main`, one for each job. A drill shows the newest push as if it failed. */
async function pushFaults(
	github: GitHub,
	repository: string,
	now: number,
	drill: boolean,
): Promise<Fault[]> {
	const runs: Listed[] = [];
	const heads: string[] = [];
	const faults: Fault[] = [];
	for (let at = now; at >= now - HORIZON; at -= DAY) {
		const day = new Date(at).toISOString().slice(0, 10);
		const query = `branch=main&event=push&created=${day}`;
		const path = `actions/workflows/cicd.yml/runs?${query}&`;
		const rows = await readAll(github, path, "workflow_runs");
		runs.push(...rows.map(listed));
		heads.push(...rows.map((row) => asString(row.head_sha, "head_sha")));
		const url = `${repository}/actions/workflows/cicd.yml`;
		faults.push(...unread(rows, `Pushes of ${day}`, Date.parse(day), url));
	}
	const jobs = new Map<string, Result[]>();
	const add = (name: string, failed: boolean, what: string, at: number, url: string): void => {
		jobs.set(name, [...(jobs.get(name) ?? []), { failed, what, at, url }]);
	};
	for (const { passed, failed, at, url, jobs: ran } of await readRuns(github, runs)) {
		for (const job of ran) {
			add(job.name, job.failed, FAILS, at, job.url);
		}
		if (passed || (failed && !ran.some((job) => job.failed))) {
			add(WHOLE_RUN, failed, "This run on `main` fails, and none of its jobs says why.", at, url);
		}
	}
	const found = [...jobs].flatMap(([name, results]) => faultOf("main", name, results));
	const [newest] = runs;
	if (drill && newest !== undefined) {
		const { at, url } = newest;
		found.push(...faultOf("drill", "Example job", [{ failed: true, what: FAILS, at, url }]));
	}
	const changes = new Map<number, string>();
	for (const { first, ...fault } of found) {
		const index = runs.findIndex(({ url }) => `${first}/`.startsWith(`${url}/`));
		const text =
			changes.get(index) ?? (await changesOf(github, heads[index] ?? "", heads[index + 1]));
		changes.set(index, text);
		faults.push({ ...fault, changes: text });
	}
	return faults;
}

/** One query for all checks with runs. The jobs come later, and only for the runs that did not pass. */
const checksQuery = (repository: string): string =>
	`query {${Object.entries(CHECKS)
		.map(([file, { environments }], index) =>
			environments === undefined
				? `
	c${index}: resource(url: "${repository}/actions/workflows/${file}") { ... on Workflow {
		name createdAt runs(first: 50, orderBy: { field: CREATED_AT, direction: DESC }) { nodes {
			event displayTitle createdAt url runAttempt checkSuite { id conclusion branch { name } } } }
	} }`
				: "",
		)
		.join("")}\n}`;

const deploymentsQuery = (repository: string, environment: string): string =>
	`query { resource(url: "${repository}") { ... on Repository { deployments(first: 20, environments: ["${environment}"], orderBy: { field: CREATED_AT, direction: DESC }) { nodes { createdAt latestStatus { state logUrl } } } } } }`;

/** The newest runs of a check, and a fault if GitHub did not list them all. */
async function runsOfCheck(
	github: GitHub,
	workflow: Record<string, unknown>,
	[file, check]: readonly [string, Check],
	url: string,
	now: number,
): Promise<{ runs: Listed[]; faults: Fault[] }> {
	if (check.crowded === true) {
		const path = `actions/workflows/${file}/runs?branch=main&`;
		const answer = asRecord(await github.get(`${path}status=success&per_page=${PAGE}`), "runs");
		// An older pass than the newest one does no harm: then this reads more runs.
		const passed = recordsOf(answer.workflow_runs, "workflow_runs").map(listed).find(isOfMain);
		const since = passed?.at ?? now - HORIZON;
		const from = new Date(since).toISOString().replace(/\.\d+/u, "");
		const rows = await readAll(github, `${path}created=%3E%3D${from}&`, "workflow_runs");
		const faults = unread(rows, `Runs of ${file}`, since, url);
		return { runs: rows.map(listed), faults };
	}
	const runs = nodesOf(workflow.runs).map((run) => {
		const suite = asRecord(run.checkSuite, "checkSuite");
		return {
			suite: asString(suite.id, "id"),
			event: asString(run.event, "event"),
			title: String(run.displayTitle),
			branch: isRecord(suite.branch) ? String(suite.branch.name) : "",
			conclusion: String(suite.conclusion),
			attempt: Number(run.runAttempt),
			at: time(run.createdAt, "createdAt"),
			url: asString(run.url, "url"),
		};
	});
	return { runs, faults: [] };
}

/** Whether a run tests the usual thing on `main`. A fork can name its branch "main". */
const isOfMain = ({ branch, event, title }: Listed): boolean =>
	branch === "main" && event !== "pull_request" && !title.endsWith(OTHER_INPUTS);

/** The reports of a check about `main`, the newest first, back to its last pass. */
async function reportsOf(github: GitHub, runs: readonly Listed[], check: Check): Promise<Result[]> {
	const usual = runs.filter(isOfMain);
	const pass = usual.find(({ conclusion, attempt }) => passes(conclusion) && attempt === 1);
	const open = pass === undefined ? usual : usual.slice(0, usual.indexOf(pass));
	const attempts = await readRuns(github, open);
	const ended = attempts.filter(
		({ passed, failed, event }) =>
			// A failed attempt of a person is no report of a scheduled check.
			passed || (failed && (check.hours === undefined || event !== "workflow_dispatch")),
	);
	return [
		...ended.map(({ failed, at, url, jobs }) => {
			const names = jobs.filter((job) => job.failed).map(({ name }) => code(name));
			const where = names.length === 0 ? "" : ` in ${names.join(", ")}`;
			return { failed, what: `The newest finished run of this check failed${where}.`, at, url };
		}),
		...(pass === undefined ? [] : [{ failed: false, what: "", at: pass.at, url: pass.url }]),
	];
}

/** The deployments to one environment that ended, the newest first. Each environment has some, so none means that GitHub hides them. */
async function deploymentsOf(
	github: GitHub,
	repository: string,
	environment: string,
): Promise<Result[]> {
	const answer = asRecord(await github.query(deploymentsQuery(repository, environment)), "answer");
	const found = asRecord(asRecord(answer.data, "data").resource, "repository");
	const nodes = nodesOf(found.deployments);
	console.log(`Read ${nodes.length} deployments to ${environment}.`);
	const ended = nodes.flatMap(({ createdAt, latestStatus }) => {
		const { state, logUrl } = isRecord(latestStatus) ? latestStatus : {};
		const failed = state === "FAILURE" || state === "ERROR";
		return failed || state === "SUCCESS" || state === "INACTIVE"
			? [
					{
						failed,
						what: "The newest promotion to this environment failed.",
						at: time(createdAt, "createdAt"),
						url: asString(logUrl, "logUrl"),
					},
				]
			: [];
	});
	if (ended.length === 0) {
		throw new Error("no deployment has a result");
	}
	return ended;
}

async function faultsOfCheck(
	github: GitHub,
	answer: unknown,
	entry: readonly [string, Check],
	url: string,
	now: number,
): Promise<Fault[]> {
	const [file, check] = entry;
	const { state = "attention", hours } = check;
	// GitHub does not know a workflow before its first run.
	const workflow = isRecord(answer) ? answer : undefined;
	const { runs, faults: missing } =
		workflow === undefined
			? { runs: [], faults: [] }
			: await runsOfCheck(github, workflow, entry, url, now);
	const reports = await reportsOf(github, runs, check);
	const about = {
		name: file,
		label: workflow === undefined ? file : asString(workflow.name, "workflow name"),
		neverPassed: reports.every(({ failed }) => failed),
		url,
	};
	const failed = faultOf(state, file, reports).map((fault) => ({ ...about, ...fault }));
	if (failed.length > 0) {
		return [...failed, ...missing];
	}
	const last =
		reports[0]?.at ?? (workflow === undefined ? now : time(workflow.createdAt, "createdAt"));
	if (hours !== undefined && now - last > hours * HOUR) {
		const what = `This check is silent. It must report every ${hours} hours, and there is no report since ${stamp(last)}.`;
		return [{ ...about, state, what, since: last + hours * HOUR }, ...missing];
	}
	if (reports.length === 0) {
		const what = "GitHub shows no result of this check. If it never ran, start it once by hand.";
		return [{ ...about, state: state === "main" ? "unknown" : state, what, since: 0 }, ...missing];
	}
	return missing;
}

/** The checks outside CI/CD whose newest report is a failure, or that did not report in time. */
async function checkFaults(github: GitHub, repository: string, now: number): Promise<Fault[]> {
	const answer = asRecord(await github.query(checksQuery(repository)), "answer");
	const answers = asRecord(answer.data, "data");
	const faults: Fault[] = [];
	for (const [index, entry] of Object.entries(CHECKS).entries()) {
		const [file, { environments }] = entry;
		const url = `${repository}/actions/workflows/${file}`;
		if (environments === undefined) {
			const read = async () => faultsOfCheck(github, answers[`c${index}`], entry, url, now);
			faults.push(...(await orUnknown(file, url, read)));
		}
		for (const name of environments ?? []) {
			const read = async () =>
				faultOf("attention", `Promotion to ${name}`, await deploymentsOf(github, repository, name));
			faults.push(...(await orUnknown(`Deployments to ${name}`, url, read)));
		}
	}
	return faults;
}

/** Everything that is wrong now. What this could not read is a fault too, so nobody calls `main` healthy without it. */
export async function readFaults(
	github: GitHub,
	repository: string,
	now: number,
	drill: boolean,
): Promise<Fault[]> {
	const url = `${repository}/actions`;
	return [
		...(await orUnknown("Pushes to main", url, async () =>
			pushFaults(github, repository, now, drill),
		)),
		...(await orUnknown("Checks and releases", url, async () =>
			checkFaults(github, repository, now),
		)),
	];
}
