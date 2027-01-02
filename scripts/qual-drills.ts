/**
 * The failure drills D1–D5 of docs/contributor/qualify-a-release.mdx. Each drill checks recovery and the public review outcome.
 *
 *   node scripts/qual-drills.ts --target k3d|staging --drill D1|D2|D3|D5|all [--minutes <watch>] [--allow-idle]
 *     [--api-url <https://host/api> --token-file <path>] [--victim <pod>] [--injection restart|external] [--item <id>]
 *
 * A drill needs work in flight to prove that no run is lost. Without a RUNNING run it injects nothing and records
 * `not-run`, unless --allow-idle asks it to prove the injection and the recovery alone. D3 has no safe automated
 * injection: the script prints the manual step and, with --item, runs its read-only checks.
 */
import { readFileSync } from "node:fs";
import { parseArgs } from "node:util";
import { asRecord, asString, parseJson } from "./lib/json.ts";

import { COMMON, commitOf, commonFrom, sleep } from "./lib/qual-args.ts";
import { items, num, path2, str } from "./lib/qual-cluster.ts";
import { decide, Evidence, RULES } from "./lib/qual-evidence.ts";
import {
	counters,
	delta,
	podHealth,
	type RunRow,
	runOutcomes,
	scrapeAll,
	type Snapshot,
	snapshot,
	sqlRows,
	usageSince,
} from "./lib/qual-state.ts";

const USAGE =
	"node scripts/qual-drills.ts --target k3d|staging --drill D1|D2|D3|D5|all [--minutes <n>] [--allow-idle] [--api-url <https://host/api> --token-file <path>] [--victim <pod>] [--injection restart|external] [--item <id>]";

const { values } = parseArgs({
	options: {
		...COMMON,
		drill: { type: "string" },
		minutes: { type: "string" },
		"api-url": { type: "string" },
		"token-file": { type: "string" },
		"allow-idle": { type: "boolean", default: false },
		victim: { type: "string" },
		injection: { type: "string", default: "restart" },
		item: { type: "string" },
	},
});
const common = commonFrom(values, USAGE);
const { cluster } = common;
const ALL = ["D1", "D2", "D3", "D5"] as const;
type Drill = (typeof ALL)[number];
const chosen: Drill[] =
	values.drill === "all" ? [...ALL] : ALL.filter((drill) => drill === values.drill);
if (chosen.length === 0) {
	throw new Error(`--drill D1|D2|D3|D5|all\n${USAGE}`);
}
const allowIdle = values["allow-idle"];

// ---------------------------------------------------------------------------------------------------

const DRILLS: Record<Drill, (evidence: Evidence, notes: string[]) => Promise<void>> = {
	D1: d1,
	D2: d2,
	D3: d3,
	D5: d5,
};

function minutes(fallback: number): number {
	return values.minutes === undefined ? fallback : Math.max(1, Number(values.minutes));
}

async function deploymentOf(
	component: string,
): Promise<{ name: string; desired: number; ready: number; available: number } | null> {
	const list = await cluster.json([
		"-n",
		cluster.namespace,
		"get",
		"deployments",
		"-l",
		`app.kubernetes.io/component=${component}`,
	]);
	const deployment = items(list)[0];
	if (deployment === undefined) {
		return null;
	}
	return {
		name: str(path2(deployment, ["metadata", "name"])),
		desired: num(path2(deployment, ["spec", "replicas"])),
		ready: num(path2(deployment, ["status", "readyReplicas"])) || 0,
		available: num(path2(deployment, ["status", "availableReplicas"])) || 0,
	};
}

async function record(
	evidence: Evidence,
	name: string,
): Promise<{ state: Snapshot; metrics: Record<string, Record<string, number>> }> {
	const [state, scrape] = await Promise.all([snapshot(cluster), scrapeAll(cluster)]);
	evidence.raw(`${name}-state.json`, state);
	evidence.raw(`${name}-metrics.json`, scrape);
	readable(state, name);
	return { state, metrics: counters(scrape) };
}

/**
 * A view that failed to read comes back as an empty list, and an empty list reads as "nothing was in flight", so a
 * check would go not-run or pass on a renamed column. A drill therefore stops on any unreadable view instead of judging.
 */
function readable(state: Snapshot, name: string): void {
	if (state.errors.length > 0) {
		throw new Error(
			`the ${name} state is unreadable, so no check can judge it: ${state.errors.join("; ")}`,
		);
	}
}

/** Watches the given runs until each has ended or moved on, or the time is up; writes every tick. */
async function watch(
	evidence: Evidence,
	stopAfterMinutes: number,
	done: (state: Snapshot) => boolean,
	tick?: () => Promise<Record<string, unknown>>,
): Promise<Snapshot> {
	const deadline = Date.now() + stopAfterMinutes * 60_000;
	let last = await snapshot(cluster);
	while (Date.now() < deadline) {
		await sleep(10_000);
		last = await snapshot(cluster);
		evidence.line("watch.jsonl", {
			runs: last.runs
				.filter((run) => run.state !== "ENDED")
				.map((run) => ({
					id: run.id,
					state: run.state,
					position: run.position,
				})),
			actions: last.actions
				.filter((action) => action.ended_at === null)
				.map((action) => ({ id: action.id, state: action.state })),
			...(last.errors.length === 0 ? {} : { errors: last.errors }),
			...(tick === undefined ? {} : await tick()),
		});
		// A tick that could not read a view proves nothing either way; the next tick reads again.
		if (last.errors.length === 0 && done(last)) {
			break;
		}
	}
	readable(last, "final");
	return last;
}

function idle(evidence: Evidence, drill: string, active: RunRow[]): boolean {
	if (active.length > 0) {
		reviewAccess();
	}
	if (active.length > 0 || allowIdle) {
		if (active.length === 0) {
			evidence.log(
				`${drill}: no run in flight; --allow-idle proves the injection and the recovery only`,
			);
		}
		return false;
	}
	evidence.notRun(
		`${drill}-precondition`,
		"a run is in flight at the injection",
		"work in flight: start a review first (smoke.ts or bench.ts starts them on staging), or pass --allow-idle for the injection alone",
		"no review is running, so the drill injected nothing",
	);
	return true;
}

// D1 -------------------------------------------------------------------------------------------------

async function d1(evidence: Evidence, notes: string[]): Promise<void> {
	const component = values.victim === undefined ? "server" : "";
	const pods = component === "" ? [] : await cluster.componentPods(component);
	const victim = values.victim ?? pods[0]?.name;
	if (victim === undefined) {
		throw new Error(`no running ${component} Pod to kill`);
	}
	const victimComponent =
		component ||
		str(
			path2(await cluster.json(["-n", cluster.namespace, "get", "pod", victim]), [
				"metadata",
				"labels",
				"app.kubernetes.io/component",
			]),
		);
	notes.push(`Victim: ${victim} (${victimComponent}).`);
	const before = await record(evidence, "before");
	const active = before.state.runs.filter((run) => run.state === "RUNNING");
	if (idle(evidence, "D1", active)) {
		return;
	}
	const openPermits = before.state.permits.filter((permit) => permit.state === "OPEN");
	const executing = before.state.actions.filter((action) => action.state === "EXECUTING");
	const killedAt = new Date().toISOString();
	evidence.log(`D1: kill ${victim} with --grace-period=0`);
	await cluster.kubectl([
		"-n",
		cluster.namespace,
		"delete",
		"pod",
		victim,
		"--grace-period=0",
		"--force",
		"--wait=false",
	]);
	const deployment = await deploymentOf(victimComponent);
	const ready: { at: number | null } = { at: null };
	const killed = Date.now();
	const after = await watch(
		evidence,
		minutes(10),
		(state) =>
			ready.at !== null &&
			active.every((run) => state.runs.find((row) => row.id === run.id)?.state === "ENDED") &&
			openPermits.every(
				(permit) => state.permits.find((row) => row.id === permit.id)?.state !== "OPEN",
			),
		async () => {
			const now = await deploymentOf(victimComponent);
			if (ready.at === null && now !== null && now.ready >= now.desired) {
				ready.at = Date.now();
			}
			return { deployment: now };
		},
	);
	const final = await record(evidence, "after");
	evidence.check({
		id: "D1-replica",
		title: "the killed replica is replaced and Ready",
		status: ready.at === null ? "fail" : "pass",
		detail:
			ready.at === null
				? `${deployment?.name ?? victimComponent} not back to ${deployment?.desired ?? "?"} Ready replicas`
				: `Ready again after ${Math.round((ready.at - killed) / 1000)} s`,
	});
	await judgeRuns(
		evidence,
		"D1",
		active,
		after,
		`${RULES} § D1: the review completes; no run is lost`,
	);
	const permits = openPermits.map((permit) => {
		const now = after.permits.find((row) => row.id === permit.id);
		return {
			id: permit.id,
			closed: now !== undefined && now.state !== "OPEN",
			state: now?.state,
		};
	});
	evidence.check(
		openPermits.length === 0
			? {
					id: "D1-permits",
					title: "in-flight model grants settle",
					status: "not-run",
					needs: "a held permit at the kill (a review that calls the model)",
					detail: "no permit was open at the kill",
				}
			: {
					id: "D1-permits",
					title: "in-flight model grants settle",
					status: permits.every((permit) => permit.closed) ? "pass" : "fail",
					rule: `${RULES} § D1: every open grant settles`,
					detail: `${permits.filter((permit) => permit.closed).length}/${permits.length} closed`,
					data: permits,
				},
	);
	const usage = await usageSince(cluster, killedAt);
	evidence.check({
		id: "D1-usage",
		title: "usage rows after the kill: cut calls UNVERIFIABLE, never zero",
		status: usage.zeroTokenVerified === 0 ? "recorded" : "fail",
		detail: `${usage.rows} rows, ${usage.calls} calls, ${usage.unverifiable} UNVERIFIABLE, ${usage.zeroTokenVerified} VERIFIED with zero tokens`,
		data: usage,
	});
	outboxCheck(evidence, "D1", executing, after);
	evidence.check({
		id: "D1-runtime",
		title: "runtime and delivery counters",
		status: "recorded",
		detail: JSON.stringify(nonZero(final.metrics, before.metrics)),
	});
}

async function judgeRuns(
	evidence: Evidence,
	drill: string,
	active: RunRow[],
	after: Snapshot,
	rule: string,
): Promise<void> {
	if (active.length === 0) {
		evidence.check({
			id: `${drill}-runs`,
			title: "no run is lost",
			status: "not-run",
			needs: "a RUNNING run at the injection",
			detail: "--allow-idle: no run was in flight",
		});
		return;
	}
	const outcomes = runOutcomes(active, after);
	evidence.check({
		id: `${drill}-runs`,
		title: "no run is lost",
		status: outcomes.some((outcome) => outcome.lost) ? "fail" : "pass",
		rule,
		detail: outcomes.map((outcome) => `${outcome.id.slice(0, 8)}: ${outcome.outcome}`).join("; "),
		data: outcomes,
	});
	await judgeReviews(evidence, drill, active, rule);
}

function reviewAccess() {
	const api = values["api-url"];
	const file = values["token-file"];
	if (
		api === undefined ||
		!api.startsWith("https://") ||
		!api.endsWith("/api") ||
		file === undefined
	) {
		throw new Error(
			"Provide --api-url https://<host>/api and --token-file to check review outcomes before injection",
		);
	}
	const token = readFileSync(file, "utf8").trim();
	if (token === "") {
		throw new Error("Empty review token");
	}
	return { api, token };
}
/**
 * A run can end COMPLETED while its review failed (preparation failed after a server kill, and the run still read
 * COMPLETED), so "no run is lost" alone is not "the review completes". This reads the review behind each REVIEW run
 * and fails on a review that ended without completing.
 */
async function judgeReviews(
	evidence: Evidence,
	drill: string,
	active: RunRow[],
	rule: string,
): Promise<void> {
	const ids = [...new Map(active.map((run) => [run.review_id, run])).values()];
	if (ids.length === 0) {
		evidence.notRun(
			`${drill}-reviews`,
			"the review behind each cut run completes",
			"a REVIEW run in flight at the injection",
			"no REVIEW run was active",
		);
		return;
	}
	const { api, token } = reviewAccess();
	const read = async () =>
		Promise.all(
			ids.map(async (run) => {
				const response = await fetch(
					`${api}/workspaces/${encodeURIComponent(run.workspace)}/practices/reviews/${encodeURIComponent(run.review_id)}`,
					{
						headers: { authorization: `Bearer ${token}` },
						redirect: "error",
						signal: AbortSignal.timeout(15_000),
					},
				);
				if (!response.ok) {
					throw new Error(`Review outcome HTTP ${response.status}`);
				}
				const review = asRecord(parseJson(await response.text()), "review");
				if (review.id !== run.review_id) {
					throw new Error("Review id mismatch");
				}
				return {
					id: run.review_id,
					status: asString(review.status, "status"),
					stop: review.stopReason == null ? "" : asString(review.stopReason, "stop"),
				};
			}),
		);

	// Review settlement may still be pending after the run ends.
	const deadline = Date.now() + 20 * 60_000;
	let reviews = await read();
	while (
		reviews.some((review) => review.status === "QUEUED" || review.status === "RUNNING") &&
		Date.now() < deadline
	) {
		await sleep(15_000);
		reviews = await read();
	}
	// PARTIAL with a withhold (`EXECUTION_INCOMPLETE`, `READINESS_REFUSED`) is an honest completion: the trust rule kept a
	// claim back. Only a review that lost its work is a failure here.
	const LOST = new Set(["EXECUTION_FAILED", "PREPARATION_FAILED"]);
	const failed = reviews.filter(
		(review) =>
			!(
				review.status === "COMPLETED" ||
				review.status === "COMPLETE" ||
				(review.status === "PARTIAL" && !LOST.has(review.stop))
			),
	);
	evidence.check({
		id: `${drill}-reviews`,
		title: "the review behind each cut run completes",
		status: failed.length === 0 && reviews.length === ids.length ? "pass" : "fail",
		rule,
		detail:
			reviews
				.map(
					(review) =>
						`${review.id.slice(0, 8)}: ${review.status}${review.stop === "" ? "" : ` ${review.stop}`}`,
				)
				.join("; ") || "no review row",
		data: reviews,
	});
}

function outboxCheck(
	evidence: Evidence,
	drill: string,
	executing: Snapshot["actions"],
	after: Snapshot,
): void {
	if (executing.length === 0) {
		evidence.notRun(
			`${drill}-outbox`,
			"an email past its write fence ends UNCERTAIN, never sent twice",
			"an action EXECUTING at the injection (send an email notice during the drill)",
			"no delivery_action was EXECUTING at the injection",
		);
		return;
	}
	const outcomes = executing.map((action) => {
		const now = after.actions.find((row) => row.id === action.id);
		return {
			id: action.id,
			kind: action.kind,
			wrote: action.write_started,
			state: now?.state ?? "gone",
			attempts: now?.attempts ?? null,
		};
	});
	const resent = outcomes.filter(
		(outcome) => outcome.wrote && outcome.state === "DONE" && outcome.kind === "EMAIL",
	);
	evidence.check({
		id: `${drill}-outbox`,
		title: "an email past its write fence ends UNCERTAIN, never sent twice",
		status: resent.length === 0 ? "pass" : "fail",
		rule: `${RULES} § D1: an EMAIL with write_started at the injection must not end DONE through a second attempt`,
		detail: outcomes
			.map((outcome) => `${outcome.kind} ${outcome.id.slice(0, 8)} → ${outcome.state}`)
			.join("; "),
		data: outcomes,
	});
}

function nonZero(
	after: Record<string, Record<string, number>>,
	before: Record<string, Record<string, number>>,
): Record<string, Record<string, number>> {
	return Object.fromEntries(
		Object.entries(after).map(([name, series]) => [
			name,
			Object.fromEntries(
				Object.entries(delta(before[name] ?? {}, series)).filter(([, value]) => value !== 0),
			),
		]),
	);
}

// D2 -------------------------------------------------------------------------------------------------

async function d2(evidence: Evidence, notes: string[]): Promise<void> {
	const before = await record(evidence, "before");
	const active = before.state.runs.filter((run) => run.state === "RUNNING");
	const pods = items(
		await cluster.json([
			"-n",
			cluster.namespace,
			"get",
			"pods",
			"-l",
			"app.kubernetes.io/component=runtime",
		]),
	).filter(
		(pod) =>
			path2(pod, ["status", "phase"]) === "Running" &&
			path2(pod, ["metadata", "deletionTimestamp"]) == null,
	);
	if (pods.length > 1) {
		throw new Error("More than one runtime Pod is running. Select a namespace with one release.");
	}
	const target = str(path2(pods[0], ["metadata", "name"]));
	if (target === "") {
		evidence.notRun(
			"D2-pod",
			"delete the runtime Pod mid-run: the replacement resumes work",
			"a review running in the runtime (start one first)",
			"no runtime Pod runs",
		);
	} else if (!idle(evidence, "D2", active)) {
		notes.push(`Deleted ${target}.`);
		evidence.log(`D2: delete runtime Pod ${target}`);
		await cluster.kubectl([
			"-n",
			cluster.namespace,
			"delete",
			"pod",
			target,
			"--wait=true",
			"--timeout=5m",
		]);
		await cluster.kubectl([
			"-n",
			cluster.namespace,
			"rollout",
			"status",
			"deployment",
			"-l",
			"app.kubernetes.io/component=runtime",
			"--timeout=5m",
		]);
		const after = await watch(evidence, minutes(10), (state) =>
			active.every((run) => state.runs.find((row) => row.id === run.id)?.ended_at != null),
		);
		await judgeRuns(
			evidence,
			"D2",
			active,
			after,
			`${RULES} § D2: the original review run completes after runtime replacement`,
		);
		const final = await record(evidence, "after");
		evidence.check({
			id: "D2-runtime",
			title: "runtime counters",
			status: "recorded",
			detail: JSON.stringify(nonZero(final.metrics, before.metrics)),
		});
	}
}

// D3 -------------------------------------------------------------------------------------------------

async function d3(evidence: Evidence, notes: string[]): Promise<void> {
	notes.push(
		"D3 has no safe automated injection: dropping a provider event needs a webhook delivery that the receiver never gets.",
		"Manual step: pick an item that is mid-review. Disable the webhook at the provider, push a second commit to its pull request, and enable the webhook again. Wait for the scheduled sync.",
		"Then run: node scripts/qual-staging-hold.ts -- node scripts/qual-drills.ts --target staging --drill D3 --item <item id> --minutes 30",
	);
	if (values.item === undefined) {
		evidence.notRun(
			"D3",
			"a lost event: the old head's review completes or is superseded; the sync finds the change",
			"the manual step above, then --item <id>",
			"manual drill: no --item given",
		);
		return;
	}
	const item = Number(values.item);
	if (!Number.isSafeInteger(item)) {
		throw new Error("--item must be a numeric item id");
	}
	const errors: string[] = [];
	const window = `now() - interval '${minutes(30) + 60} minutes'`;
	const reviews = await sqlRows(
		cluster,
		`SELECT id, item_version, status, stop_reason, created_at, completed_at FROM review
		  WHERE item_id = ${item} AND created_at > ${window} ORDER BY created_at`,
		errors,
		"review",
		{
			id: "string",
			item_version: "string",
			status: "string",
			stop_reason: "string?",
			created_at: "string",
			completed_at: "string?",
		},
	);
	const [latest] = await sqlRows(
		cluster,
		`SELECT item_version, recorded_at FROM item_event WHERE item_id = ${item} ORDER BY recorded_at DESC LIMIT 1`,
		errors,
		"item_event",
		{ item_version: "string", recorded_at: "string" },
	);
	evidence.raw("d3-reviews.json", { reviews, latest, errors });
	if (errors.length > 0) {
		evidence.check({
			id: "D3-harness",
			title: "the D3 reads completed",
			status: "fail",
			detail: errors.join("; "),
		});
		return;
	}
	const current = reviews.filter((review) => review.item_version === latest?.item_version);
	evidence.check({
		id: "D3-sync",
		title: "the scheduled sync finds the missed change: the item's latest version has a review",
		status: decide(
			[
				[latest === undefined, "not-run"],
				[current.length > 0, "pass"],
			],
			"fail",
		),
		...(latest === undefined ? { needs: "an item_event for the item" } : {}),
		detail: `latest version ${latest?.item_version ?? "?"}: ${current.length} reviews`,
	});
	const older = reviews.filter((review) => review.item_version !== latest?.item_version);
	evidence.check({
		id: "D3-old-head",
		title: "the old head's review completed or was superseded",
		status: decide(
			[
				[older.length === 0, "not-run"],
				[older.every((review) => review.completed_at !== null), "pass"],
			],
			"fail",
		),
		...(older.length === 0 ? { needs: "a review of the old head in the window" } : {}),
		detail:
			older
				.map((review) => `${review.id.slice(0, 8)} ${review.status} ${review.stop_reason ?? ""}`)
				.join("; ") || "none",
	});
	evidence.notRun(
		"D3-head",
		"no delivered feedback names a head the item no longer has",
		"a reviewer's read of the delivered feedback against the latest version above",
	);
}

interface Rolled {
	component: string;
	deployment: { name: string; desired: number };
}

/** The lowest available replica count of each component while the update rolls, sampled every 2 s. */
async function watchAvailability(
	evidence: Evidence,
	components: Rolled[],
	restart: boolean,
): Promise<Record<string, number>> {
	const lowest: Record<string, number> = {};
	const until = Date.now() + minutes(10) * 60_000;
	let rolled = false;
	while (Date.now() < until && !rolled) {
		const states = await Promise.all(
			components.map(async (entry) => ({
				component: entry.component,
				now: await deploymentOf(entry.component),
				rollout: await cluster.kubectlRaw([
					"-n",
					cluster.namespace,
					"rollout",
					"status",
					`deployment/${entry.deployment.name}`,
					"--watch=false",
				]),
			})),
		);
		for (const state of states) {
			lowest[state.component] = Math.min(
				lowest[state.component] ?? Number.POSITIVE_INFINITY,
				state.now?.available ?? 0,
			);
		}
		evidence.line("availability.jsonl", {
			states: states.map((state) => ({
				component: state.component,
				available: state.now?.available,
				ready: state.now?.ready,
				rollout: state.rollout.stdout.trim(),
			})),
		});
		rolled =
			restart && states.every((state) => /successfully rolled out/u.test(state.rollout.stdout));
		await sleep(2000);
	}
	return lowest;
}

/** D5's precondition: a server that two replicas and a PodDisruptionBudget keep available through an update. */
async function checkPdb(
	evidence: Evidence,
	server: { desired: number } | undefined,
): Promise<void> {
	const pdbs = items(await cluster.json(["-n", cluster.namespace, "get", "poddisruptionbudgets"]));
	evidence.raw(
		"pdbs.json",
		pdbs.map((pdb) => ({
			name: str(path2(pdb, ["metadata", "name"])),
			spec: path2(pdb, ["spec"]),
		})),
	);
	const serverPdb = pdbs.find(
		(pdb) =>
			str(path2(pdb, ["spec", "selector", "matchLabels", "app.kubernetes.io/component"])) ===
			"server",
	);
	if (serverPdb === undefined || (server?.desired ?? 0) < 2) {
		evidence.notRun(
			"D5-pdb",
			"server ×2 with a PDB that keeps one replica",
			"server replicas ≥ 2 and a server PodDisruptionBudget",
			`server replicas ${server?.desired ?? 0}, PDB ${serverPdb === undefined ? "absent" : "present"}`,
		);
	} else {
		evidence.check({
			id: "D5-pdb",
			title: "server ×2 with a PDB",
			status: "pass",
			detail: `replicas ${server?.desired ?? 0}, PDB ${str(path2(serverPdb, ["metadata", "name"]))}`,
		});
	}
}

// D5 -------------------------------------------------------------------------------------------------

async function d5(evidence: Evidence, notes: string[]): Promise<void> {
	const found = await Promise.all(
		["server"].map(async (component) => ({
			component,
			deployment: await deploymentOf(component),
		})),
	);
	const components = found.filter(
		(entry): entry is { component: string; deployment: NonNullable<typeof entry.deployment> } =>
			entry.deployment !== null,
	);
	const before = await record(evidence, "before");
	const active = before.state.runs.filter((run) => run.state === "RUNNING");
	if (idle(evidence, "D5", active)) {
		return;
	}
	await checkPdb(evidence, components.find((entry) => entry.component === "server")?.deployment);
	const executing = before.state.actions.filter((action) => action.state === "EXECUTING");
	const { injection } = values;
	if (injection === "restart") {
		for (const entry of components) {
			evidence.log(`D5: rollout restart deployment/${entry.deployment.name}`);
			await cluster.kubectl([
				"-n",
				cluster.namespace,
				"rollout",
				"restart",
				`deployment/${entry.deployment.name}`,
			]);
		}
		notes.push(
			"Injection: `kubectl rollout restart` of the server (the same rolling replacement as `helm upgrade` with a new image, without changing the image).",
		);
	} else {
		notes.push(
			"Injection: external. Someone ran `helm upgrade` with a new image while this script watched.",
		);
	}
	const lowest = await watchAvailability(evidence, components, injection === "restart");
	for (const entry of components) {
		const kept = (lowest[entry.component] ?? 0) >= 1;
		const detail = `lowest available replicas ${lowest[entry.component] ?? 0} (desired ${entry.deployment.desired})`;
		const title = `the ${entry.component} keeps an available replica through the update`;
		// One server replica cannot stay available through its own replacement; the rule assumes server ×2.
		const single = entry.component === "server" && entry.deployment.desired < 2 && !kept;
		evidence.check(
			single
				? {
						id: `D5-available-${entry.component}`,
						title,
						status: "not-run",
						needs: "server replicas ≥ 2",
						detail: `${detail}: one replica on this release`,
					}
				: { id: `D5-available-${entry.component}`, title, status: kept ? "pass" : "fail", detail },
		);
	}
	const after = await watch(evidence, Math.max(1, minutes(10) / 2), (state) =>
		active.every((run) => state.runs.find((row) => row.id === run.id)?.state === "ENDED"),
	);
	const outcomes = runOutcomes(active, after);
	evidence.check(
		active.length === 0
			? {
					id: "D5-no-run-cut",
					title: "no run is cut by the update",
					status: "not-run",
					needs: "a RUNNING run at the injection",
					detail: "--allow-idle: no run was in flight",
				}
			: {
					id: "D5-no-run-cut",
					title: "no run is cut by the update",
					status: outcomes.some((outcome) => outcome.lost) ? "fail" : "pass",
					rule: `${RULES} § D5: no run is cut`,
					detail: outcomes
						.map((outcome) => `${outcome.id.slice(0, 8)}: ${outcome.outcome}`)
						.join("; "),
				},
	);
	if (active.length > 0) {
		await judgeReviews(
			evidence,
			"D5",
			active,
			`${RULES} § D5: the review completes through the update`,
		);
	}
	outboxCheck(evidence, "D5", executing, after);
	const final = await record(evidence, "after");
	evidence.check({
		id: "D5-runtime",
		title: "runtime and delivery counters",
		status: "recorded",
		detail: JSON.stringify(nonZero(final.metrics, before.metrics)),
	});
	evidence.raw("pods-after.json", await podHealth(cluster, cluster.namespace));
}

// Last, so that every constant above is initialized before the drills run.
const description = await cluster.describe();
const commit = await commitOf();
let failed = false;
for (const drill of chosen) {
	const evidence = new Evidence(common.out, `drill-${drill}-${common.target}`);
	evidence.raw("cluster.json", description);
	const notes: string[] = [];
	try {
		await DRILLS[drill](evidence, notes);
	} catch (error) {
		evidence.check({
			id: `${drill}-harness`,
			title: "the drill harness completed",
			status: "fail",
			detail: error instanceof Error ? error.message : String(error),
		});
	}
	const verdict = evidence.finish({ command: common.command, commit, cluster: description }, notes);
	failed ||= verdict === "FAIL";
}
process.exitCode = failed ? 1 : 0;
