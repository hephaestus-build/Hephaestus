/**
 * A self-hoster's release change on a cluster: install the latest published release with its own chart, images and
 * scripts, then upgrade to the candidate with the candidate's chart. An upgrade from a release before 1.0.0, or to one
 * whose migration guide says "Stop every role", takes the three phases of docs/admin/upgrade.mdx § Stopped schema
 * upgrades; any other takes one rolling upgrade. Both end with the candidate's readiness and authenticated-read checks.
 * Entry-specific steps of a migration note are not part of the drill.
 *
 * Then a release must take a queued review on the migrated schema. After a stopped upgrade, that is the candidate. After
 * a rolling upgrade, it is the previous release: the drill returns every role to it, as an operator does when the new
 * release fails after its migration (docs/admin/runtime-roles.mdx § Rollouts and rollback), and then rolls forward to
 * the candidate.
 */
import { randomUUID } from "node:crypto";
import { cp, mkdir, mkdtemp, readFile, readdir, rm, symlink } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { isDeepStrictEqual, parseArgs } from "node:util";

import {
	NAMESPACE,
	portForward,
	psql,
	RELEASE,
	releaseKeys,
	revision,
	secretData,
	signInPod,
} from "./kubernetes-cluster.ts";
import { syntheticApi, syntheticSession } from "./lib/capacity-seed.ts";
import { changedPostgresql } from "./lib/chart-postgresql.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { stopEveryRoleEntries } from "./lib/migration-guide.ts";
import { latestReleaseOf } from "./lib/previous-release.ts";
import { output, run } from "./lib/process.ts";
import { renamedVariables } from "./lib/renamed-settings.ts";

const ROOT = path.resolve(import.meta.dirname, "..");
/** The candidate's review fixture, and the review it seeds with its practice and item. */
const FIXTURE = "server/application/src/test/resources/db/practice-native/result-parent.sql";
const REVIEW = "00000000-0000-0000-0000-000000978011";
/** The fixture's pull request. The fixture also fits releases whose items have no tool, and the migrated schema requires one. */
const FIXTURE_ITEM = `INSERT INTO item(id,workspace_id,kind,source_id)
VALUES(978006,978001,'scm.pull_request',42);`;
const ITEM_WITH_TOOL = `INSERT INTO item(id,workspace_id,kind,source_id,source_tool)
VALUES(978006,978001,'scm.pull_request',42,'GITHUB');`;
/** A goal of a person in the previous release. The migration compares each goal with its copy before it drops the table. */
const GOAL = {
	account: 978_010,
	id: "00000000-0000-4000-8000-000000978010",
	words: "Explain the purpose of each change.",
};
/** The review model's endpoint, which nothing answers: the review ends before it calls a model. */
const MODEL_URL = "http://127.0.0.1:9/v1";
const PROTOCOL = "openai-completions";
/** The sandbox namespace of a previous release's test install (its scripts/kubernetes-cluster.ts). */
const SANDBOXES = "hephaestus-sandboxes";
/** Keeps the drill's sandbox claim until the drill removes it. */
const FINALIZER = "hephaestus.build/upgrade-drill";
const SIGN_IN = `${RELEASE}-upgrade-sign-in`;

const { values } = parseArgs({
	options: {
		work: { type: "string" },
		images: { type: "string" },
		commit: { type: "string" },
		profile: { type: "string", default: "dev" },
	},
});
const { commit, profile } = values;
if (values.work === undefined || values.images === undefined || commit === undefined) {
	throw new Error(
		"Usage: node scripts/chart-upgrade-drill.ts --work <dir> --images <candidate images file> --commit <sha> [--profile dev]",
	);
}

// The cluster script runs in two checkouts, so both paths are absolute.
const work = path.resolve(values.work);
const images = path.resolve(values.images);
await mkdir(work, { recursive: true, mode: 0o700 });

const previous = latestReleaseOf(commit);
if (previous === undefined) {
	throw new Error(`No published release is merged into ${commit}`);
}
const resolved = await output("git", ["rev-parse", `${previous}^{commit}`], { cwd: ROOT });
const previousCommit = resolved.trim();
const fragmentFiles = await readdir(path.join(ROOT, ".migration"));
const fragments = await Promise.all(
	fragmentFiles
		.filter((file) => file.endsWith(".md") && file !== "README.md")
		.map(async (file) => readFile(path.join(ROOT, ".migration", file), "utf8")),
);
const stops = stopEveryRoleEntries(
	await readFile(path.join(ROOT, "MIGRATION.md"), "utf8"),
	fragments,
	previous.slice(1),
);
console.log(
	`Upgrading ${previous} (${previousCommit}) to ${commit}: ${stops.length > 0 ? `stopped, because ${stops.join("; ")}` : "rolling"}.`,
);

const cluster = async (cwd: string, ...args: string[]) =>
	run(process.execPath, [path.join(cwd, "scripts", "kubernetes-cluster.ts"), ...args], { cwd });
const settings = (...pairs: string[]) => pairs.flatMap((pair) => ["--set", pair]);

const checkout = await mkdtemp(path.join(tmpdir(), "previous-release-"));
await run("git", ["worktree", "add", "--detach", checkout, previousCommit], { cwd: ROOT });
try {
	// The previous release's scripts need packages; the candidate's install serves them for a few releases' drift.
	await symlink(path.join(ROOT, "node_modules"), path.join(checkout, "node_modules"), "dir");
	const previousImages = path.join(work, "previous-images.tsv");
	await run(
		process.execPath,
		["scripts/resolve-release-images.ts", previousCommit, previousImages],
		{
			cwd: checkout,
		},
	);

	console.log(`Installing ${previous} with its own chart and images.`);
	// The previous release, installed as that release installs.
	await cluster(
		checkout,
		"prepare",
		"--work",
		work,
		"--images",
		previousImages,
		"--commit",
		previousCommit,
		"--gateway",
	);
	await cluster(checkout, "gateway", "--work", work);
	await cluster(checkout, "install", "--work", work, "--profile", profile);
	await cluster(checkout, "verify");
	const previousRevision = await revision();
	const storesGoal = await savePersonalGoal();

	// The candidate prepares a copy of the work directory: phase 1 still applies the previous release's values.
	const candidateWork = `${work}-candidate`;
	await cp(work, candidateWork, { recursive: true });
	await cluster(
		ROOT,
		"prepare",
		"--work",
		candidateWork,
		"--images",
		images,
		"--commit",
		commit,
		"--gateway",
	);
	await keepsRenamedKeys();

	// server.stopped stops the servers and keeps the count that sizes PostgreSQL.
	const phase1 = ["server.stopped=true", "migration.enabled=false"];
	// The new chart first applies in phase 2, or in the rolling upgrade. Each release builds the PostgreSQL image again
	// with the distribution's current security fixes, so its image may change there and restart PostgreSQL once. Its
	// arguments, memory, probe timeouts and startup allowance can change in that same restart. Any other change
	// to its Pod template fails the drill, and phase 3 must keep PostgreSQL.
	const firstApply = stops.length > 0 ? ["server.stopped=true"] : [];
	const postgresqlChanges = changedPostgresql(
		await render(checkout, work, profile, ...(stops.length > 0 ? phase1 : [])),
		await render(ROOT, candidateWork, profile, ...firstApply),
	);
	const firstApplyCommand = postgresqlChanges.length > 0 ? "install" : "upgrade";
	if (postgresqlChanges.length > 0) {
		console.log(
			`The new chart changes PostgreSQL's ${postgresqlChanges.join(", ")}, so PostgreSQL restarts once when it first applies.`,
		);
	}

	if (stops.length > 0) {
		console.log("Phase 1: the current chart stops every role.");
		// Phase 1: the current chart stops every role, and no old Pod remains.
		await cluster(
			checkout,
			"upgrade",
			"--work",
			work,
			"--profile",
			profile,
			...settings(...phase1),
		);
		await run("kubectl", [
			"--namespace",
			NAMESPACE,
			"wait",
			"--for=delete",
			"pod",
			"--selector",
			"app.kubernetes.io/component in (server,runtime)",
			"--timeout=20m",
		]);
	}
	if (stops.length > 0) {
		await removesLeftSandbox();
		console.log("Phase 2: the new chart migrates with every role stopped.");
		// Phase 2: the new chart migrates with every role stopped; Helm waits for the migration Job.
		await cluster(
			ROOT,
			firstApplyCommand,
			"--work",
			candidateWork,
			"--profile",
			profile,
			...settings(...firstApply),
		);
	}
	console.log(
		stops.length > 0 ? "Phase 3: the new roles start." : "Rolling upgrade to the new chart.",
	);
	// Phase 3, or the rolling upgrade: the new roles start. Phase 3 must keep PostgreSQL.
	await cluster(
		ROOT,
		stops.length > 0 ? "upgrade" : firstApplyCommand,
		"--work",
		candidateWork,
		"--profile",
		profile,
	);
	await cluster(ROOT, "verify");
	console.log(`The chart of ${previous} upgraded to ${commit}.`);
	if (storesGoal) {
		await keepsPersonalGoal();
	}

	if (stops.length > 0) {
		console.log(
			`${previous} does not run on the new schema, so ${commit} takes the queued review.`,
		);
		await takesQueuedReview(commit, await serverDeployment());
	} else {
		await previousReleaseTakesReview(previous, previousRevision);
		console.log(`Rolling forward to ${commit}.`);
		// If the new chart changed PostgreSQL, the rollback changed it back, and the new chart changes it again.
		await cluster(ROOT, firstApplyCommand, "--work", candidateWork, "--profile", profile);
		await cluster(ROOT, "verify");
	}
	// The last step of the operator, when no rollback is left.
	await releaseKeys("--remove-old-keys");
} finally {
	await run("git", ["worktree", "remove", "--force", checkout], { cwd: ROOT });
	await rm(checkout, { recursive: true, force: true });
}

/** Fails unless each key that the previous release has under an old name has the same value under its new name. */
async function keepsRenamedKeys() {
	const data = await secretData(`${RELEASE}-app`, NAMESPACE);
	const pairs = await renamedVariables();
	const changed = pairs.filter(([before, after]) => before in data && data[before] !== data[after]);
	if (changed.length > 0) {
		throw new Error(
			`The upgrade gave a new value to ${changed.map(([, after]) => after).join(", ")}`,
		);
	}
}

/**
 * A stopped server can leave a sandbox behind. The commands of docs/admin/upgrade.mdx § Remove previous sandbox
 * workloads must refuse to go on while it cannot be deleted, and must remove it on the next run.
 */
async function removesLeftSandbox() {
	const api = "sandboxclaims.extensions.agents.x-k8s.io";
	const installed = await output("kubectl", [
		"get",
		"crd",
		api,
		"--ignore-not-found",
		"-o",
		"name",
	]);
	if (installed.trim() === "") {
		return;
	}
	const guide = await readFile(path.join(ROOT, "docs/admin/upgrade.mdx"), "utf8");
	const commands =
		/### Remove previous sandbox workloads\n[\s\S]*?\n {3}```bash\n(?<block>[\s\S]*?)\n {3}```/u.exec(
			guide,
		)?.groups?.block;
	if (commands === undefined) {
		throw new Error("docs/admin/upgrade.mdx has no commands that remove the previous sandboxes");
	}
	const remove = async () =>
		output("bash", ["-c", commands], {
			env: { ...process.env, sandbox_namespace: SANDBOXES, namespace: NAMESPACE, release: RELEASE },
		});
	const name = "upgrade-drill-left";
	const claim = {
		apiVersion: "extensions.agents.x-k8s.io/v1beta1",
		kind: "SandboxClaim",
		metadata: {
			name,
			namespace: SANDBOXES,
			labels: { "hephaestus.build/sandbox-id": randomUUID() },
			finalizers: [FINALIZER],
		},
		spec: { warmPoolRef: { name: `${RELEASE}-sandbox-review` } },
	};
	await output("kubectl", ["apply", "--filename", "-"], { input: JSON.stringify(claim) });
	await run("kubectl", [
		"--namespace",
		SANDBOXES,
		"wait",
		"--for=create",
		`pod/${name}`,
		"--timeout=5m",
	]);
	const copy = await writeSandboxCopy(name);
	let refusal: unknown;
	try {
		await remove();
	} catch (error) {
		refusal = error;
	}
	if (refusal === undefined) {
		throw new Error(
			"The commands that remove the previous sandboxes passed while a claim remained",
		);
	}
	// Only the drill's own finalizer goes. The one of the foreground deletion still waits for the Pod.
	const left = asRecord(
		parseJson(
			await output("kubectl", ["--namespace", SANDBOXES, "get", api, name, "--output", "json"]),
		),
		"sandbox claim",
	);
	const finalizers = asArray(
		asRecord(left.metadata, "claim metadata").finalizers,
		"claim finalizers",
	).filter((finalizer) => finalizer !== FINALIZER);
	await run("kubectl", [
		"--namespace",
		SANDBOXES,
		"patch",
		api,
		name,
		"--type=merge",
		"--patch",
		JSON.stringify({ metadata: { finalizers } }),
	]);
	await remove();
	if (await copy.exists()) {
		throw new Error("The commands passed while a file of the removed sandbox stayed on its node");
	}
	console.log(
		"The commands of the upgrade guide removed the sandbox that the stopped server left, and its files.",
	);
}

/** Puts a file in the sandbox's workspace on its node, as a review does. A k3d node is a container of the same name. */
async function writeSandboxCopy(pod: string) {
	await run("kubectl", [
		"--namespace",
		SANDBOXES,
		"wait",
		"--for=condition=PodScheduled",
		`pod/${pod}`,
		"--timeout=5m",
	]);
	const placed = await output("kubectl", [
		"--namespace",
		SANDBOXES,
		"get",
		"pod",
		pod,
		"--output=jsonpath={.metadata.uid} {.spec.nodeName}",
	]);
	const [uid = "", node = ""] = placed.trim().split(" ");
	if (uid === "" || node === "") {
		throw new Error(`The sandbox Pod ${pod} has no node`);
	}
	const directory = `/var/lib/kubelet/pods/${uid}/volumes/kubernetes.io~empty-dir/workspace`;
	const onNode = async (script: string) =>
		output("docker", ["exec", node, "sh", "-c", script, "sh", directory]);
	await onNode(
		'for _ in $(seq 120); do [ -d "$1" ] && echo copy > "$1/upgrade-drill" && exit 0; sleep 1; done; exit 1',
	);
	return {
		exists: async () => {
			const found = await onNode('if [ -e "$1/upgrade-drill" ]; then echo yes; fi');
			return found.trim() === "yes";
		},
	};
}

/** Saves a goal in the previous release, and answers false if that release has no table of personal goals. */
async function savePersonalGoal(): Promise<boolean> {
	const table = await psql("SELECT to_regclass('public.personal_goal') IS NOT NULL");
	if (table.trim() !== "t") {
		console.log("The previous release has no table of personal goals, so the drill checks none.");
		return false;
	}
	await psql(`BEGIN;
		INSERT INTO account (id, display_name, status) VALUES (${GOAL.account}, 'Goal owner', 'ACTIVE');
		INSERT INTO personal_goal (account_id, goal_id, words, revision)
		VALUES (${GOAL.account}, '${GOAL.id}', '${GOAL.words}', 1);
		COMMIT;`);
	return true;
}

/** Fails unless the goal is in the person's profile. It chose no workspace, so it arrives ended. */
async function keepsPersonalGoal() {
	const row =
		await psql(`SELECT json_build_object('account', account_id, 'words', words, 'startedBy', started_by,
		'state', state) FROM learning_goal WHERE id = '${GOAL.id}'`);
	const expected = {
		account: GOAL.account,
		words: GOAL.words,
		startedBy: "PERSON",
		state: "ENDED",
	};
	if (row === "" || !isDeepStrictEqual(parseJson(row), expected)) {
		throw new Error(`The upgrade did not keep the personal goal: ${row === "" ? "no row" : row}`);
	}
	console.log("The upgrade kept the personal goal.");
}

async function serverDeployment(): Promise<unknown> {
	return parseJson(
		await output("kubectl", [
			"--namespace",
			NAMESPACE,
			"get",
			"deployment",
			`${RELEASE}-server`,
			"--output",
			"json",
		]),
	);
}

/**
 * Returns the release to the Helm revision of the previous release, which must then take a queued review. The rollback
 * applies the whole previous revision: its migration Job runs again and applies nothing, and a changed PostgreSQL
 * template restarts PostgreSQL.
 */
async function previousReleaseTakesReview(release: string, previousRevision: number) {
	console.log(
		`Returning the release to ${release}, revision ${previousRevision}, on the migrated schema.`,
	);
	await run("helm", [
		"rollback",
		RELEASE,
		String(previousRevision),
		"--namespace",
		NAMESPACE,
		"--wait=watcher",
		"--wait-for-jobs",
		"--timeout",
		"20m",
	]);
	const deployment = await serverDeployment();
	// A server that does not run the restored image is the candidate's. Once those servers are gone, only the previous
	// release can take the review.
	const image = serverImage(deployment);
	const servers = asArray(
		asRecord(
			parseJson(
				await output("kubectl", [
					"--namespace",
					NAMESPACE,
					"get",
					"pods",
					"--selector",
					"app.kubernetes.io/component=server",
					"--output",
					"json",
				]),
			),
			"server Pods",
		).items,
		"server Pods",
	);
	const candidateServers = servers
		.filter((pod) => serverImage(pod) !== image)
		.map(
			(pod) =>
				`pod/${asString(asRecord(asRecord(pod, "Pod").metadata, "Pod metadata").name, "Pod name")}`,
		);
	if (candidateServers.length > 0) {
		await run("kubectl", [
			"--namespace",
			NAMESPACE,
			"wait",
			"--for=delete",
			...candidateServers,
			"--timeout=10m",
		]);
	}
	await takesQueuedReview(release, deployment);
}

/**
 * Queues a review with its run and target as RunSelection stores them, and waits until the release ends the run.
 * The fixture is also read by migration tests, so the drill adds what only a start needs: practices switched on, review
 * settings, and the review method that the server stores with each planned practice.
 * Hibernate does not validate the native queries of the start, so only a start proves them: a query that fails leaves
 * the run queued. The reviewed work has no provider, so the run must end at its evidence. The server reads the evidence
 * only after the checks of the workspace, the people and their AI choice (docs/contributor/database-migration.mdx
 * § Start of a queued review).
 */
async function takesQueuedReview(release: string, deployment: unknown) {
	const fixture = await readFile(path.join(ROOT, FIXTURE), "utf8");
	if (!fixture.includes(FIXTURE_ITEM)) {
		throw new Error(`${FIXTURE} does not hold its pull request in the expected form.`);
	}
	try {
		await psql(fixture.replace(FIXTURE_ITEM, ITEM_WITH_TOOL));
	} catch (error) {
		throw new Error(
			`The candidate's fixture ${FIXTURE} does not fit the migrated schema: ${error instanceof Error ? error.message : String(error)}`,
			{ cause: error },
		);
	}
	await bindReviewModel(deployment);
	const runId = randomUUID();
	await psql(`BEGIN;
		UPDATE workspace SET practices_enabled = true WHERE id = 978001;
		INSERT INTO review_settings (workspace_id, version) VALUES (978001, 0) ON CONFLICT DO NOTHING;
		UPDATE review_practice SET about = 'AUTHOR', method = jsonb_build_object('epoch', 1, 'models', '[]'::jsonb,
			'modelDigest', public.review_model_digest('[]'::jsonb))
		WHERE workspace_id = 978001 AND review_id = '${REVIEW}';
		INSERT INTO review_person (workspace_id, review_id, account_id, role)
		VALUES (978001, '${REVIEW}', 978003, 'AUTHOR');
		INSERT INTO review_assignment (run_id, workspace_id, review_id, workflow_version, dependencies, queued_at, last_position)
		VALUES ('${runId}', 978001, '${REVIEW}', '{"workflow":"upgrade-drill","version":"1"}', '[]', now(), 0);
		INSERT INTO review_target (id, workspace_id, review_id, run_id, practice_version_id, practice_id, item_id,
			person_account_id, role)
		VALUES ('${randomUUID()}', 978001, '${REVIEW}', '${runId}', 978005, 978004, 978006, 978003, 'AUTHOR');
		COMMIT;`);

	const deadline = Date.now() + 10 * 60_000;
	for (;;) {
		const row =
			await psql(`SELECT json_build_object('attempted', a.last_start_attempt_at, 'ended', a.ended_at,
				'reason', t.reason, 'review', r.status)
			FROM review_assignment a JOIN review r ON r.id = a.review_id JOIN review_target t ON t.run_id = a.run_id
			WHERE a.run_id = '${runId}'`);
		const state = asRecord(parseJson(row === "" ? "null" : row), `run ${runId}`);
		if (state.ended !== null) {
			// The run stores WITHHELD for refused access and for missing evidence. Only the log names the step.
			const log = await output("kubectl", [
				"--namespace",
				NAMESPACE,
				"logs",
				"--selector",
				"app.kubernetes.io/component=server",
				"--tail=-1",
			]);
			const refusal = log
				.split("\n")
				.find((line) => line.includes("runtime.start.refused") && line.includes(runId));
			if (refusal === undefined || !/"step":"evidence"/u.test(refusal)) {
				throw new Error(
					`${release} ended the queued review before it read the evidence: ${JSON.stringify(state)} ${refusal ?? "No server logged the refusal."}`,
				);
			}
			console.log(
				`${release} took the queued review on the migrated schema: ${JSON.stringify(state)}.`,
			);
			return;
		}
		if (Date.now() > deadline) {
			throw new Error(
				`${release} did not take the queued review on the migrated schema in 10 minutes: ${JSON.stringify(state)}`,
			);
		}
		await sleep(5000);
	}
}

/** The image of the server container in a Deployment or a Pod. */
function serverImage(workload: unknown): string {
	const root = asRecord(workload, "server workload");
	const spec = asRecord(root.spec, "server spec");
	const podSpec =
		"template" in spec
			? asRecord(asRecord(spec.template, "server template").spec, "server Pod spec")
			: spec;
	const containers = asArray(podSpec.containers, "server containers").map((container) =>
		asRecord(container, "server container"),
	);
	const server = containers.find((container) => container.name === "server") ?? containers[0];
	return asString(server?.image, "server image");
}

/**
 * Binds a review model to the fixture's workspace through the running release's own API, as the seeded upgrade does:
 * an instance connection on an endpoint that nothing answers, with a NO_CHARGE price. The release's servers refuse the
 * e2e sign-in, so a one-shot Pod of that release's server template signs the instance administrator in.
 */
async function bindReviewModel(deployment: unknown): Promise<void> {
	await run("kubectl", [
		"--namespace",
		NAMESPACE,
		"delete",
		"pod",
		SIGN_IN,
		"--ignore-not-found",
		"--wait=true",
	]);
	await output("kubectl", ["apply", "--filename", "-"], {
		input: JSON.stringify(signInPod(deployment, SIGN_IN)),
	});
	let forward: { port: number; stop: () => void } | undefined;
	try {
		await run("kubectl", [
			"--namespace",
			NAMESPACE,
			"wait",
			"--for=jsonpath={.status.containerStatuses[0].ready}=true",
			`pod/${SIGN_IN}`,
			"--timeout=10m",
		]);
		forward = await portForward(SIGN_IN, 8080);
		const base = `http://127.0.0.1:${forward.port}/api`;
		const token = await syntheticSession(base, "root", true);
		await psql(`INSERT INTO membership (workspace_id, account_id, role)
			SELECT 978001, id, 'ADMIN' FROM account WHERE primary_email = 'root@dev.invalid' ON CONFLICT DO NOTHING`);
		const api = syntheticApi(base, token);
		const connection = asRecord(
			await api("POST", "/admin/llm/connections", {
				displayName: "Upgrade drill",
				baseUrl: MODEL_URL,
				apiProtocol: PROTOCOL,
				apiKey: "upgrade-drill-key",
				enabled: true,
			}),
			"connection",
		);
		const model = asRecord(
			await api("POST", `/admin/llm/connections/${String(connection.id)}/models`, {
				displayName: "Upgrade drill model",
				upstreamModelId: "upgrade-drill-model",
			}),
			"model",
		);
		const modelId = Number(model.id);
		await api("PUT", `/admin/llm/models/${modelId}/price`, {
			pricingMode: "NO_CHARGE",
			note: "Drill model",
		});
		await api("PATCH", `/admin/llm/models/${modelId}`, { enabled: true });
		await api("PUT", `/admin/llm/models/${modelId}/sharing`, { visibility: "PUBLIC" });
		await api("PUT", "/workspaces/native-results/model-assignments/PRACTICE_REVIEW", {
			instanceModelId: modelId,
			enabled: true,
		});
	} catch (error) {
		const logs = await output("kubectl", [
			"--namespace",
			NAMESPACE,
			"logs",
			SIGN_IN,
			"--tail=200",
		]).catch(String);
		console.log(`The sign-in Pod's log:\n${logs}`);
		throw error;
	} finally {
		forward?.stop();
		await run("kubectl", [
			"--namespace",
			NAMESPACE,
			"delete",
			"pod",
			SIGN_IN,
			"--ignore-not-found",
			"--wait=false",
		]);
	}
}

/** The chart of a checkout rendered offline with a profile, a work directory's values and settings. */
async function render(tree: string, workValues: string, chartProfile: string, ...pairs: string[]) {
	const chart = path.join(tree, "deploy", "chart", "hephaestus");
	return output("helm", [
		"template",
		RELEASE,
		chart,
		"--namespace",
		NAMESPACE,
		"--values",
		path.join(chart, "profiles", `${chartProfile}.yaml`),
		"--values",
		path.join(workValues, "values.yaml"),
		...settings(...pairs),
	]);
}
