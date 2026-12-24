import { createHash } from "node:crypto";
import {
	lstat,
	mkdir,
	readdir,
	readFile,
	readlink,
	realpath,
	rename,
	rm,
	stat,
	symlink,
	writeFile,
} from "node:fs/promises";
import path from "node:path";

import { isCommit, parseInventory } from "./commit-image-lock.ts";
import { commitChartValues, renderChartValues, type ChartValues } from "./kubernetes-chart.ts";
import { isSet, requiredEnv } from "./lib/env.ts";
import { asArray, asRecord, asString, parseJson, readJsonFile } from "./lib/json.ts";
import { output, run, succeeds } from "./lib/process.ts";
import { compareVersions, parseVersion } from "./lib/release-version.ts";
import { chartPackageName } from "./release-chart.ts";

/**
 * A black-holed connection must not hold a tick until the unit's start timeout; the next tick
 * retries, and the failure metric says why this one did not.
 */
const FETCH_TIMEOUT_MS = 5 * 60_000;

/** The units this host runs, kept with its reconciler tooling by `syncUnits`. */
const UNIT_FILES = ["hephaestus-reconcile.service", "hephaestus-reconcile.timer"] as const;
const SYSTEMD_UNITS = "/etc/systemd/system";

/**
 * A condition an operator resolves, such as a missing promotion or a removed chart profile.
 * The entry point prints the corrective action and exits non-zero without a defect's stack trace.
 */
export class OperatorActionRequiredError extends Error {
	constructor(message: string) {
		super(message);
		this.name = "OperatorActionRequiredError";
	}
}

const MAJOR_DOWNGRADE_RECOVERY =
	"A major downgrade requires a database restore. Pause reconciliation and follow https://docs.hephaestus.build/admin/pull-based-deployment#recover-a-stopped-cutover before restoring writers.";

export interface Channel {
	/** What this channel asks the host to run: a release tag, or the commit a build came from. */
	release: string;
	/** Set only by a commit channel: the digests to run, pinned by the channel's own signature. */
	images?: Readonly<Record<string, string>>;
	allowRollback?: boolean;
	freeze?: boolean;
	/** Take this channel's PostgreSQL pin now instead of the one the host carries. */
	refreshDatabaseImage?: boolean;
}

export interface AppliedState {
	release: string;
	/** The last accepted deploy-state commit, which every environment's promotion moves. */
	channelCommit: string;
	/** The `requestIdentity` of the request last applied; absent in records written earlier. */
	channelIdentity?: string;
	appliedAt: string;
	/** The release's source commit as the signed lock named it; absent in records written earlier. */
	commit?: string;
	/** The last other release this host ran, whose tree pruning keeps for a rollback. */
	previous?: string;
	/** {@link valuesDigest} of the site values and profiles the release was last applied with; absent in records written earlier. */
	valuesDigest?: string;
}

export type Decision =
	| { action: "apply"; release: string }
	| { action: "noop"; reason: string }
	| { action: "refuse"; reason: string };

export const RELEASE_TAG =
	/^v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-rc\.(?:0|[1-9]\d*))?$/u;
const CHANNEL_NAME = /^[a-z0-9]+(?:-[a-z0-9]+)*$/u;
const SHA256_HEX = /^[0-9a-f]{64}$/u;
const IMAGE_KEY = /^HEPHAESTUS_IMAGE_[A-Z0-9_]+$/u;
const IMAGE_DIGEST = /^[^\s@]+@sha256:[0-9a-f]{64}$/u;

export { isCommit } from "./commit-image-lock.ts";

/** What a channel may ask a host to run: a published release, or a commit of the default branch. */
export function isTarget(value: string): boolean {
	return RELEASE_TAG.test(value) || isCommit(value);
}

function optionalBoolean(value: unknown, label: string): boolean {
	if (value === undefined) {
		return false;
	}
	if (typeof value !== "boolean") {
		throw new TypeError(`${label} must be a boolean`);
	}
	return value;
}

/**
 * A channel names either a release or a commit.
 *
 * A release is a published artifact: its lock, provenance and signature are fetched and verified
 * before anything runs, which is what production is promoted with. A commit is a build of the
 * default branch, and carries the digests to run in the channel itself — they are covered by the
 * channel's own signature, so the same authority stands behind them without a release having to
 * exist. That is what lets an environment follow the default branch continuously.
 */
export function parseChannel(value: unknown): Channel {
	const record = asRecord(value, "channel");
	const allowRollback = optionalBoolean(record.allowRollback, "channel.allowRollback");
	const freeze = optionalBoolean(record.freeze, "channel.freeze");
	const refreshDatabaseImage = optionalBoolean(
		record.refreshDatabaseImage,
		"channel.refreshDatabaseImage",
	);

	if (record.commit !== undefined) {
		if (record.release !== undefined) {
			throw new Error("channel names both a release and a commit; it must name one");
		}
		const commit = asString(record.commit, "channel.commit");
		if (!isCommit(commit)) {
			throw new Error(`channel.commit must be a full 40-character commit, not ${commit}`);
		}
		return {
			release: commit,
			images: parseImages(record.images),
			allowRollback,
			freeze,
			refreshDatabaseImage,
		};
	}

	const release = asString(record.release, "channel.release");
	if (!RELEASE_TAG.test(release)) {
		throw new Error(
			`channel.release must be an immutable vX.Y.Z or vX.Y.Z-rc.N tag, not ${release}`,
		);
	}
	return { release, allowRollback, freeze };
}

/** The channel file the promotion signs, in the shape `parseChannel` reads back. */
export function serializeChannel(channel: Channel): string {
	const { release, images, allowRollback = false, freeze = false } = channel;
	// Only a commit channel carries an image pin, so only it can be asked to stop carrying one.
	const record = images
		? {
				commit: release,
				images,
				allowRollback,
				freeze,
				refreshDatabaseImage: channel.refreshDatabaseImage ?? false,
			}
		: { release, allowRollback, freeze };
	return `${JSON.stringify(record, null, "\t")}\n`;
}

/**
 * The digest-pinned images a commit channel gives the chart. Every value is a
 * digest: a tag would let the registry answer with something else later, which is the whole reason
 * the release path pins digests too.
 */
function parseImages(value: unknown): Readonly<Record<string, string>> {
	const record = asRecord(value, "channel.images");
	const images: Record<string, string> = {};
	for (const [key, reference] of Object.entries(record)) {
		if (!IMAGE_KEY.test(key)) {
			throw new Error(`channel.images has an unusable name ${key}`);
		}
		const pinned = asString(reference, `channel.images.${key}`);
		if (!IMAGE_DIGEST.test(pinned)) {
			throw new Error(`channel.images.${key} must be pinned by digest, not ${pinned}`);
		}
		images[key] = pinned;
	}
	if (Object.keys(images).length === 0) {
		throw new Error("channel.images names no image");
	}
	return images;
}

const releaseParts = (release: string): string[] => release.slice(1).split(".");
const releaseMajor = (release: string) => BigInt(releaseParts(release)[0] ?? "0");
/** A candidate of a major's first stable release, such as `v1.0.0-rc.6`; not of a patch, such as `v1.0.1-rc.1`. */
const isMajorCandidate = (release: string) => /^v\d+\.0\.0-/u.test(release);

function compareReleases(left: string, right: string): number {
	const from = parseVersion(left.slice(1));
	const to = parseVersion(right.slice(1));
	if (!from || !to) {
		throw new Error("invalid release version");
	}
	return compareVersions(from, to);
}

/**
 * The signed request a channel file and its signature bundle make together, as a SHA-256 of the two
 * as length-prefixed fields, so no other split of the same bytes names the same request. A promotion
 * signs anew every time, so promoting the same target again is a new request.
 */
export function requestIdentity(channelJson: string, signature: string): string {
	const hash = createHash("sha256");
	for (const field of [channelJson, signature]) {
		const bytes = Buffer.from(field, "utf8");
		hash.update(`${bytes.length}:`);
		hash.update(bytes);
	}
	return hash.digest("hex");
}

/**
 * Whether the channel's request is the one `applied` records. Promoting another environment moves the
 * channel commit too, so only this channel's own request says whether anything was asked. A record
 * written before requests were kept has only the commit it accepted, and the channel at that commit
 * is the request it applied.
 */
function isAppliedRequest(
	applied: AppliedState,
	channelCommit: string,
	channelIdentity: string,
): boolean {
	return applied.channelIdentity === undefined
		? applied.channelCommit === channelCommit
		: applied.channelIdentity === channelIdentity;
}

/** Whether the host already runs what the channel and the site values ask for. */
function runsAlready(
	channel: Channel,
	applied: AppliedState | undefined,
	channelCommit: string,
	channelIdentity: string,
	valuesChanged: boolean,
): boolean {
	// A new request naming the release already applied is a re-promotion, and re-applying is how a
	// host that was hand-patched during an incident converges. A freeze only keeps automatic
	// promotion away, so freezing what already runs asks the host for nothing, unless the same
	// request also asks for the commit's database image. Changed site values are the operator's own
	// request to this host, so they re-apply the running release even on an unchanged or frozen channel.
	const freezesWhatRuns = channel.freeze === true && channel.refreshDatabaseImage !== true;
	return (
		applied?.release === channel.release &&
		!valuesChanged &&
		(freezesWhatRuns || isAppliedRequest(applied, channelCommit, channelIdentity))
	);
}

export function decide(
	channel: Channel,
	applied: AppliedState | undefined,
	channelCommit: string,
	/** The `requestIdentity` of the channel this environment reads at `channelCommit`. */
	channelIdentity: string,
	advances: boolean,
	/** Whether what the channel asks for is behind what is already running. */
	targetPrecedesApplied = false,
	/** Whether the site values or profiles differ from those the running release was applied with. */
	valuesChanged = false,
): Decision {
	if (applied && channelCommit !== applied.channelCommit && !advances) {
		return {
			action: "refuse",
			reason: `channel commit ${channelCommit.slice(0, 8)} does not descend from the last accepted channel`,
		};
	}
	if (runsAlready(channel, applied, channelCommit, channelIdentity, valuesChanged)) {
		return { action: "noop", reason: `already running ${channel.release}` };
	}
	// Two builds of the default branch can finish out of order, and the later-finishing older build
	// writes the newer channel commit — so channel ancestry says nothing about which build a channel
	// carries. What runs has to be compared with what is asked for, and for commits only the host's
	// clone can answer that, so the caller resolves it and passes the answer in.
	if (applied && targetPrecedesApplied && channel.allowRollback !== true) {
		return {
			action: "refuse",
			reason: `${channel.release} is behind the running ${applied.release}; set allowRollback to move back deliberately`,
		};
	}
	// Releases are also ordered by version, which catches a rewind without consulting a clone.
	const ordered = RELEASE_TAG.test(channel.release) && RELEASE_TAG.test(applied?.release ?? "");
	if (
		applied &&
		ordered &&
		compareReleases(channel.release, applied.release) < 0 &&
		channel.allowRollback !== true
	) {
		return {
			action: "refuse",
			reason: `${channel.release} precedes ${applied.release}; set allowRollback to move back deliberately`,
		};
	}
	return { action: "apply", release: channel.release };
}

/**
 * The stored image pins and source of a commit channel. The chart's release values name this commit.
 */
export function commitLockEnvironment(
	commit: string,
	images: Readonly<Record<string, string>>,
): string {
	const lines = [`IMAGE_TAG=${commit}`, `HEPHAESTUS_RELEASE_COMMIT=${commit}`];
	for (const [key, image] of Object.entries(images).toSorted(([left], [right]) =>
		left < right ? -1 : 1,
	)) {
		lines.push(`${key}=${image}`);
	}
	return `${lines.join("\n")}\n`;
}

const epochSeconds = (date: Date): number => Math.floor(date.getTime() / 1000);

export function renderMetrics(state: {
	channel: string;
	release: string;
	commit: string;
	success: boolean;
	now: Date;
	lastSuccessAt?: Date;
	/** The applied record predates the kept commit, so the tooling waits for the next apply. */
	toolingPending?: boolean;
}): string {
	const lines = [
		"# HELP hephaestus_deploy_info The release this host currently runs.",
		"# TYPE hephaestus_deploy_info gauge",
		`hephaestus_deploy_info{channel="${state.channel}",release="${state.release}",channel_commit="${state.commit}"} 1`,
		"# HELP hephaestus_deploy_reconcile_success Whether the last reconcile attempt succeeded.",
		"# TYPE hephaestus_deploy_reconcile_success gauge",
		`hephaestus_deploy_reconcile_success ${state.success ? 1 : 0}`,
		"# HELP hephaestus_deploy_reconcile_timestamp_seconds When the last reconcile attempt ran.",
		"# TYPE hephaestus_deploy_reconcile_timestamp_seconds gauge",
		`hephaestus_deploy_reconcile_timestamp_seconds ${epochSeconds(state.now)}`,
		"# HELP hephaestus_deploy_tooling_pending Whether the host still waits for an apply to record the tooling it should run.",
		"# TYPE hephaestus_deploy_tooling_pending gauge",
		`hephaestus_deploy_tooling_pending ${state.toolingPending === true ? 1 : 0}`,
	];
	if (state.lastSuccessAt) {
		lines.push(
			"# HELP hephaestus_deploy_last_success_timestamp_seconds When the release this host runs was applied.",
			"# TYPE hephaestus_deploy_last_success_timestamp_seconds gauge",
			`hephaestus_deploy_last_success_timestamp_seconds ${epochSeconds(state.lastSuccessAt)}`,
		);
	}
	return `${lines.join("\n")}\n`;
}

function lockValues(lockEnv: string, key: string): string[] {
	return lockEnv
		.split("\n")
		.filter((line) => line.startsWith(`${key}=`))
		.map((line) => line.slice(key.length + 1).trim());
}

export function lockedReleaseCommit(lockEnv: string): string {
	const values = lockValues(lockEnv, "HEPHAESTUS_RELEASE_COMMIT");
	if (values.length !== 1 || !isCommit(values[0] ?? "")) {
		throw new Error("release lock must contain one source commit");
	}
	return values[0] ?? "";
}

const POSTGRES_IMAGE = "HEPHAESTUS_IMAGE_POSTGRES";

/**
 * The paths whose change makes CI rebuild the PostgreSQL image, as `cicd.yml` names them; one test
 * holds the two lists together. CI rebuilds on more than these — see `commitImages`.
 */
export const POSTGRES_IMAGE_INPUTS = [
	"docker/postgres/**",
	".github/workflows/ci-images.yml",
	".github/workflows/reusable-docker-build.yml",
	"docker/docker-bake.hcl",
] as const;

/**
 * The images a commit channel runs on this host: the channel's, except that PostgreSQL stays at the
 * pin the host last applied unless `rebuilt` says to take the channel's.
 *
 * A commit channel names a new PostgreSQL digest on every commit — `docker/postgres/Dockerfile` says
 * why the image is rebuilt that often — and Kubernetes replaces a Pod whose image changed, which
 * drops every connection pool and kills the practice reviews in flight. A release is applied as
 * signed: its lock is the artifact its evidence describes, so this never touches one.
 */
export function carryPostgresImage(
	images: Readonly<Record<string, string>>,
	appliedLockEnv: string | undefined,
	rebuilt: boolean,
): Readonly<Record<string, string>> {
	const pinned = images[POSTGRES_IMAGE];
	if (rebuilt || appliedLockEnv === undefined || pinned === undefined) {
		return images;
	}
	const [kept, ...rest] = lockValues(appliedLockEnv, POSTGRES_IMAGE);
	if (kept === undefined || rest.length > 0 || !IMAGE_DIGEST.test(kept)) {
		return images;
	}
	// The digest is kept, never the repository it sits in: a channel naming the image somewhere else
	// is naming a different image rather than a rebuild of this one.
	if (kept.slice(0, kept.indexOf("@")) !== pinned.slice(0, pinned.indexOf("@"))) {
		return images;
	}
	return { ...images, [POSTGRES_IMAGE]: kept };
}

export interface ChartSettings {
	release: string;
	namespace: string;
	/** Values files in the chart's `profiles/`, without `.yaml`, each applied over the one before. */
	profiles: readonly string[];
	helm: string;
}

const KUBERNETES_NAME = /^[a-z0-9](?:[a-z0-9-]{0,51}[a-z0-9])?$/u;
const PROFILE_NAME = /^[a-z0-9-]+$/u;

export function chartSettings(environment: NodeJS.ProcessEnv): ChartSettings {
	const setting = (name: string, fallback: string): string => {
		const value = environment[name];
		return isSet(value) ? value : fallback;
	};
	const settings = {
		release: setting("HEPHAESTUS_CHART_RELEASE", "hephaestus"),
		namespace: setting("HEPHAESTUS_CHART_NAMESPACE", "hephaestus"),
		profiles: setting("HEPHAESTUS_CHART_PROFILE", "small")
			.split(/[\s,]+/u)
			.filter(Boolean),
		helm: setting("HEPHAESTUS_HELM", "helm"),
	};
	for (const [name, value] of [
		["HEPHAESTUS_CHART_RELEASE", settings.release],
		["HEPHAESTUS_CHART_NAMESPACE", settings.namespace],
	] as const) {
		if (!KUBERNETES_NAME.test(value)) {
			throw new Error(`${name} must be lowercase letters, digits and hyphens, not ${value}`);
		}
	}
	const unusable = settings.profiles.filter((profile) => !PROFILE_NAME.test(profile));
	if (settings.profiles.length === 0 || unusable.length > 0) {
		throw new Error(
			`HEPHAESTUS_CHART_PROFILE must name profiles of lowercase letters, digits and hyphens, not ${unusable.join(", ") || "none"}`,
		);
	}
	return settings;
}

/**
 * The operator's inputs to the chart that do not come with a release: the site values and the profile
 * names. A release's own files, images and chart change with the release, which the channel orders.
 */
export function valuesDigest(settings: ChartSettings, siteValues: string): string {
	const site = createHash("sha256").update(siteValues).digest("hex");
	return createHash("sha256")
		.update(JSON.stringify({ profiles: settings.profiles, site }))
		.digest("hex");
}

async function readSiteValuesDigest(config: HostConfig): Promise<string | undefined> {
	try {
		return valuesDigest(config.chart, await readFile(siteValuesPath(config), "utf8"));
	} catch (error) {
		if (error instanceof Error && "code" in error && error.code === "ENOENT") {
			return undefined;
		}
		throw error;
	}
}

function siteValuesPath(config: HostConfig): string {
	return path.join(config.secretsDirectory, "chart.yaml");
}

/** The release tree's values file of each profile, in order; a profile the tree lacks is refused. */
export async function profileFiles(
	settings: ChartSettings,
	releaseTree: string,
): Promise<string[]> {
	const files = settings.profiles.map((profile) =>
		path.join(releaseTree, "deploy/chart/hephaestus/profiles", `${profile}.yaml`),
	);
	for (const [index, file] of files.entries()) {
		try {
			await stat(file);
		} catch (error) {
			// Only an absent file is the operator's profile choice; any other error is the host's.
			if (!(error instanceof Error && "code" in error && error.code === "ENOENT")) {
				throw error;
			}
			throw new OperatorActionRequiredError(
				`the release has no chart profile ${settings.profiles[index] ?? ""}. Remove or replace it in HEPHAESTUS_CHART_PROFILE before retrying reconciliation (${file}).`,
			);
		}
	}
	return files;
}

/**
 * One `helm upgrade --install` of the release tree's chart: the profiles in order, the operator's
 * site values, and last the lock's images and release, so that no site value can run an image the
 * lock does not name.
 */
export function helmArguments(
	settings: ChartSettings,
	releaseTree: string,
	profiles: readonly string[],
	imagesFile: string,
	siteValuesFile: string,
	timeoutSeconds: number,
	chart = path.join(releaseTree, "deploy/chart/hephaestus"),
	rollback = true,
): string[] {
	return [
		"upgrade",
		"--install",
		settings.release,
		chart,
		"--namespace",
		settings.namespace,
		...profiles.flatMap((file) => ["--values", file]),
		"--values",
		siteValuesFile,
		"--values",
		imagesFile,
		...(rollback ? ["--rollback-on-failure"] : []),
		"--wait=watcher",
		"--wait-for-jobs",
		"--timeout",
		`${timeoutSeconds}s`,
	];
}

interface HostConfig {
	channel: string;
	chart: ChartSettings;
	checkout: string;
	/** The installed verifier tree: advances after an apply, and can be advanced by the operator. */
	tooling: string;
	stateDirectory: string;
	secretsDirectory: string;
	metricsFile?: string;
	waitTimeoutSeconds: number;
	promoteIdentity: string;
}

function hostConfig(environment: NodeJS.ProcessEnv): HostConfig {
	const channel = requiredEnv(environment, "HEPHAESTUS_CHANNEL");
	if (!CHANNEL_NAME.test(channel)) {
		throw new Error("HEPHAESTUS_CHANNEL must contain lowercase letters, digits, and hyphens");
	}
	const stateDirectory = environment.STATE_DIRECTORY ?? "/var/lib/hephaestus";
	// A new chart Pod waits up to 10 minutes for the migrated schema, so Helm needs more than that.
	const waitTimeoutSeconds = Number(environment.HEPHAESTUS_WAIT_TIMEOUT ?? 2700);
	if (!Number.isSafeInteger(waitTimeoutSeconds) || waitTimeoutSeconds <= 0) {
		throw new Error("HEPHAESTUS_WAIT_TIMEOUT must be a positive integer");
	}
	return {
		channel,
		chart: chartSettings(environment),
		checkout: path.join(stateDirectory, "checkout"),
		tooling: path.join(stateDirectory, "tooling"),
		stateDirectory,
		secretsDirectory: environment.HEPHAESTUS_SECRETS ?? "/etc/hephaestus",
		metricsFile: environment.HEPHAESTUS_METRICS_FILE,
		waitTimeoutSeconds,
		promoteIdentity: requiredEnv(environment, "HEPHAESTUS_PROMOTE_IDENTITY"),
	};
}

function checkApplied(applied: AppliedState): void {
	if (!isTarget(applied.release)) {
		throw new Error("applied.release must be a vX.Y.Z tag or a commit");
	}
	if (!isCommit(applied.channelCommit)) {
		throw new Error("applied.channelCommit must be a Git commit");
	}
	if (applied.channelIdentity !== undefined && !SHA256_HEX.test(applied.channelIdentity)) {
		throw new Error("applied.channelIdentity must be a SHA-256 digest");
	}
	if (applied.commit !== undefined && !isCommit(applied.commit)) {
		throw new Error("applied.commit must be a Git commit");
	}
	if (applied.previous !== undefined && !isTarget(applied.previous)) {
		throw new Error("applied.previous must be a vX.Y.Z tag or a commit");
	}
	if (applied.valuesDigest !== undefined && !SHA256_HEX.test(applied.valuesDigest)) {
		throw new Error("applied.valuesDigest must be a SHA-256 digest");
	}
	if (
		!Number.isFinite(Date.parse(applied.appliedAt)) ||
		new Date(applied.appliedAt).toISOString() !== applied.appliedAt
	) {
		throw new Error("applied.appliedAt must be an ISO timestamp");
	}
}

export async function readApplied(file: string): Promise<AppliedState | undefined> {
	try {
		const record = asRecord(await readJsonFile(file), "applied state");
		const applied = {
			release: asString(record.release, "applied.release"),
			channelCommit: asString(record.channelCommit, "applied.channelCommit"),
			...(record.channelIdentity === undefined
				? {}
				: { channelIdentity: asString(record.channelIdentity, "applied.channelIdentity") }),
			appliedAt: asString(record.appliedAt, "applied.appliedAt"),
			...(record.commit === undefined ? {} : { commit: asString(record.commit, "applied.commit") }),
			...(record.previous === undefined
				? {}
				: { previous: asString(record.previous, "applied.previous") }),
			...(record.valuesDigest === undefined
				? {}
				: { valuesDigest: asString(record.valuesDigest, "applied.valuesDigest") }),
		};
		checkApplied(applied);
		return applied;
	} catch (error) {
		if (error instanceof Error && "code" in error && error.code === "ENOENT") {
			return undefined;
		}
		throw error;
	}
}

/** Renamed into place: a scrape landing mid-write would otherwise publish a truncated series. */
async function writeAtomic(file: string, contents: string): Promise<void> {
	const temporary = `${file}.tmp`;
	await writeFile(temporary, contents);
	await rename(temporary, file);
}

function fetchOptions(config: HostConfig): { cwd: string; signal: AbortSignal } {
	return { cwd: config.checkout, signal: AbortSignal.timeout(FETCH_TIMEOUT_MS) };
}

/** The commit `ref` names in `checkout`. Trimmed because a SHA is compared and interpolated. */
async function revision(checkout: string, ref: string): Promise<string> {
	const sha = await output("git", ["rev-parse", ref], { cwd: checkout });
	return sha.trim();
}

/**
 * Whether this tick handed over to newer recorded-release tooling. Runs before anything else, and in
 * particular before the channel is parsed: a tick that stopped between recording a release and
 * adopting its tooling would otherwise read the next channel with the tooling that release
 * replaced. The recorded release's tree is rebuilt at the commit the signed lock named if it is gone
 * and checked either way, so what is adopted is that release and nothing that happens to sit at its
 * path. A newer installed verifier is retained, including one an operator installed by hand.
 * Node keeps running the module it loaded, so when the link moved, this tick ends here and the
 * next one runs the adopted tooling.
 */
async function adoptedAppliedTooling(
	config: HostConfig,
	applied: AppliedState,
	unitsDirectory: string,
): Promise<boolean> {
	const commit = appliedCommit(applied);
	if (commit === undefined) {
		// Nothing on disk tells an accepted tree from one a failed re-promotion staged, so a record
		// from before the commit was kept is never completed from a tree or a lock: the next apply
		// records the commit, and until then the host reports the tooling as pending.
		console.log(
			`${applied.release} was recorded before its commit was kept; keeping the current tooling until the next apply`,
		);
		return false;
	}
	const { tree } = await ensureReleaseTree(
		config.checkout,
		releasesDirectory(config),
		applied.release,
		commit,
	);
	if (await followTooling(config, tree, unitsDirectory)) {
		console.log(`Adopted the tooling of ${applied.release}; the next run uses it`);
		return true;
	}
	return false;
}

/** The channel at the tip of deploy-state, parsed only after cosign accepted its signature. */
async function fetchSignedChannel(
	config: HostConfig,
): Promise<{ channel: Channel; channelCommit: string; channelIdentity: string }> {
	await run(
		"git",
		["fetch", "--quiet", "origin", "+refs/heads/deploy-state:refs/remotes/origin/deploy-state"],
		fetchOptions(config),
	);
	const channelCommit = await revision(config.checkout, "refs/remotes/origin/deploy-state");
	const channelPath = `channels/${config.channel}.json`;
	// An environment nobody has promoted yet has no channel file. That is the first thing a new
	// host meets, so say which channel is missing and what publishes it rather than letting git's
	// "path does not exist" surface as an unhandled exec failure.
	if (
		!(await succeeds("git", ["cat-file", "-e", `${channelCommit}:${channelPath}`], {
			cwd: config.checkout,
		}))
	) {
		throw new OperatorActionRequiredError(
			`no ${channelPath} on deploy-state: the "${config.channel}" environment has not been ` +
				"promoted yet. Run the Release / Promote workflow for it and this host applies it on the next tick.",
		);
	}
	// Not trimmed: the channel must reach cosign byte for byte as it was signed.
	const channelJson = await output("git", ["show", `${channelCommit}:${channelPath}`], {
		cwd: config.checkout,
	});
	const signature = await output("git", ["show", `${channelCommit}:${channelPath}.sigstore.json`], {
		cwd: config.checkout,
	});

	// Verifying before parsing keeps unverified bytes from reaching any decision.
	const scratch = path.join(config.stateDirectory, "channel");
	await mkdir(scratch, { recursive: true });
	await writeFile(path.join(scratch, "channel.json"), channelJson);
	await writeFile(path.join(scratch, "channel.sigstore.json"), signature);
	await run("cosign", [
		"verify-blob",
		"--bundle",
		path.join(scratch, "channel.sigstore.json"),
		// Cosign cannot verify the certificate's environment claim, so the gate is expressed as the
		// identity of the workflow the environment protects: only an approved run can produce it.
		"--certificate-identity",
		config.promoteIdentity,
		"--certificate-oidc-issuer",
		"https://token.actions.githubusercontent.com",
		path.join(scratch, "channel.json"),
	]);
	return {
		channel: parseChannel(parseJson(channelJson)),
		channelCommit,
		channelIdentity: requestIdentity(channelJson, signature),
	};
}

/** A commit channel must descend from the accepted source, including a recorded release's source. */
async function targetIsBehindApplied(
	config: HostConfig,
	channel: Channel,
	applied: AppliedState | undefined,
): Promise<boolean> {
	if (!applied || RELEASE_TAG.test(channel.release)) {
		return false;
	}
	const previous = appliedCommit(applied);
	if (previous === undefined) {
		throw new OperatorActionRequiredError(
			"The applied release has no recorded source commit. Pause reconciliation and promote the installed release again to record its source, then select a commit channel.",
		);
	}
	await run(
		"git",
		["fetch", "--quiet", "origin", "+refs/heads/main:refs/remotes/origin/main"],
		fetchOptions(config),
	);
	for (const commit of [channel.release, previous]) {
		if (
			!(await succeeds("git", ["cat-file", "-e", `${commit}^{commit}`], { cwd: config.checkout }))
		) {
			throw new Error(
				`cannot order ${channel.release} against ${applied.release}: ${commit} is unknown here`,
			);
		}
	}
	const behind =
		channel.release !== previous &&
		!(await succeeds("git", ["merge-base", "--is-ancestor", previous, channel.release], {
			cwd: config.checkout,
		}));
	if (
		behind &&
		channel.allowRollback === true &&
		RELEASE_TAG.test(applied.release) &&
		releaseMajor(applied.release) >= 1n
	) {
		throw new OperatorActionRequiredError(MAJOR_DOWNGRADE_RECOVERY);
	}
	return behind;
}

/**
 * Moves the accepted channel commit forward. What runs, since when, and what to roll back to are facts
 * of the last apply, so they stay; `channelIdentity` is the request that runs.
 */
async function recordUnchanged(
	config: HostConfig,
	appliedFile: string,
	applied: AppliedState | undefined,
	channelCommit: string,
	channelIdentity: string | undefined,
	startedAt: Date,
	siteDigest: string | undefined,
): Promise<void> {
	// A record from before the digest was kept adopts the current values: they are what runs, unless an
	// operator changed them in the same tick as the upgrade of this tooling.
	const recordedDigest = applied?.valuesDigest ?? siteDigest;
	if (
		applied &&
		(applied.channelCommit !== channelCommit ||
			applied.channelIdentity !== channelIdentity ||
			applied.valuesDigest !== recordedDigest)
	) {
		await writeAtomic(
			appliedFile,
			`${JSON.stringify({ ...applied, channelCommit, channelIdentity, ...(recordedDigest === undefined ? {} : { valuesDigest: recordedDigest }) }, null, "\t")}\n`,
		);
	}
	if (isSet(config.metricsFile) && applied) {
		await writeAtomic(
			config.metricsFile,
			renderMetrics({
				channel: config.channel,
				release: applied.release,
				commit: channelCommit,
				success: true,
				now: startedAt,
				lastSuccessAt: new Date(applied.appliedAt),
				toolingPending: appliedCommit(applied) === undefined,
			}),
		);
	}
}

/** Prepare the signed release package or the verified image pins for a commit chart. */
async function prepareDeployment(
	config: HostConfig,
	channel: Channel,
	applied: AppliedState | undefined,
	release: string,
	releaseCommit: string,
	releaseTree: string,
): Promise<{ lockEnv: string; chartPackage?: string }> {
	if (channel.images === undefined) {
		const directory = path.join(config.stateDirectory, "chart");
		await mkdir(directory, { recursive: true });
		for (const entry of await readdir(directory, { withFileTypes: true })) {
			if (entry.isDirectory() && /^\.(?:release|chart)-/u.test(entry.name)) {
				await rm(path.join(directory, entry.name), { recursive: true, force: true });
			}
		}
		await run(
			process.execPath,
			[
				path.join(import.meta.dirname, "prepare-release-chart.ts"),
				release,
				releaseCommit,
				directory,
				config.chart.helm,
				path.join(releaseTree, "security/release-images.json"),
			],
			{ signal: AbortSignal.timeout(FETCH_TIMEOUT_MS * 3), stdin: "ignore" },
		);
		return {
			lockEnv: "",
			chartPackage: path.join(directory, chartPackageName(release)),
		};
	}
	const lockDirectory = locksDirectory(config);
	await mkdir(lockDirectory, { recursive: true });
	const lockFile = path.join(lockDirectory, `${release}.env`);
	const images = await commitImages(
		config.checkout,
		lockDirectory,
		applied,
		releaseCommit,
		channel.images,
		channel.refreshDatabaseImage,
	);
	await writeFile(lockFile, commitLockEnvironment(release, images), { mode: 0o600 });
	const lockEnv = await readFile(lockFile, "utf8");
	return { lockEnv };
}

export async function main(unitsDirectory = SYSTEMD_UNITS): Promise<void> {
	const config = hostConfig(process.env);
	// kubectl and Helm use client-go discovery data; release trees must stay immutable.
	process.env.KUBECACHEDIR = path.join(config.stateDirectory, "kubernetes-cache");
	const appliedFile = path.join(config.stateDirectory, "applied.json");
	const applied = await readApplied(appliedFile);
	const startedAt = new Date();

	await mkdir(config.stateDirectory, { recursive: true });
	await mkdir(locksDirectory(config), { recursive: true });
	if (applied && (await adoptedAppliedTooling(config, applied, unitsDirectory))) {
		return;
	}

	const { channel, channelCommit, channelIdentity } = await fetchSignedChannel(config);
	const advances =
		applied && channelCommit !== applied.channelCommit
			? await succeeds(
					"git",
					["merge-base", "--is-ancestor", applied.channelCommit, channelCommit],
					{
						cwd: config.checkout,
					},
				)
			: true;
	const siteDigest = await readSiteValuesDigest(config);
	const valuesChanged =
		applied?.valuesDigest !== undefined &&
		siteDigest !== undefined &&
		applied.valuesDigest !== siteDigest;
	const decision = decide(
		channel,
		applied,
		channelCommit,
		channelIdentity,
		advances,
		await targetIsBehindApplied(config, channel, applied),
		valuesChanged,
	);

	if (decision.action === "refuse") {
		throw new Error(decision.reason);
	}
	if (decision.action === "noop") {
		console.log(`No change: ${decision.reason}`);
		// A no-op means this request is the one that runs, which a record from before requests were kept
		// learns here.
		await recordUnchanged(
			config,
			appliedFile,
			applied,
			channelCommit,
			channelIdentity,
			startedAt,
			siteDigest,
		);
		return;
	}
	if (valuesChanged && applied.release === decision.release) {
		console.log(`Site values changed: applying ${decision.release} again`);
	}

	// A release arrives as a tag; a commit is only reachable through the branch it is on, because a
	// server does not serve an arbitrary object by name unless it is configured to.
	await run(
		"git",
		RELEASE_TAG.test(decision.release)
			? ["fetch", "--quiet", "origin", "tag", decision.release, "--no-tags"]
			: ["fetch", "--quiet", "origin", "+refs/heads/main:refs/remotes/origin/main"],
		fetchOptions(config),
	);
	const releaseCommit = await revision(config.checkout, `${decision.release}^{commit}`);
	const { tree: releaseTree } = await ensureReleaseTree(
		config.checkout,
		releasesDirectory(config),
		decision.release,
		releaseCommit,
	);
	const { lockEnv, chartPackage } = await prepareDeployment(
		config,
		channel,
		applied,
		decision.release,
		releaseCommit,
		releaseTree,
	);
	// A re-promotion of the running release keeps the rollback target the host already had.
	const previous = applied?.release === decision.release ? applied.previous : applied?.release;
	await applyChart(
		config,
		config.chart,
		decision.release,
		previous,
		releaseTree,
		lockEnv,
		chartPackage,
		applied,
	);

	// After Helm finished a cutover in an earlier tick, this adopts the current file. The last phase applies its
	// counts by hand before the timer resumes, and an older digest would start the roles mid-cutover.
	const finishedAt = new Date();
	await writeAtomic(
		appliedFile,
		`${JSON.stringify({ release: decision.release, channelCommit, channelIdentity, appliedAt: finishedAt.toISOString(), commit: releaseCommit, previous, ...(siteDigest === undefined ? {} : { valuesDigest: siteDigest }) }, null, "\t")}\n`,
	);
	if (isSet(config.metricsFile)) {
		await writeAtomic(
			config.metricsFile,
			renderMetrics({
				channel: config.channel,
				release: decision.release,
				commit: channelCommit,
				success: true,
				now: finishedAt,
				lastSuccessAt: finishedAt,
			}),
		);
	}
	console.log(`Applied ${decision.release} to Helm release ${config.chart.release}`);
	// Only after verification and apply can the host advance its verifier along the source history.
	await followTooling(config, releaseTree, unitsDirectory);
	// Last, so a prune that fails leaves this release running, recorded and adopted; the next apply
	// prunes again.
	await pruneReleases(config, [decision.release, previous]);
}

/** The images a verified lock names, by the `HEPHAESTUS_IMAGE_*` keys that the lock writers use. */
function lockedImages(lockEnv: string): Record<string, string> {
	const images: Record<string, string> = {};
	for (const line of lockEnv.split("\n")) {
		const separator = line.indexOf("=");
		const key = line.slice(0, separator);
		if (separator > 0 && IMAGE_KEY.test(key)) {
			images[key] = line.slice(separator + 1).trim();
		}
	}
	return images;
}

const HELM_PENDING = /^pending-(?:install|upgrade|rollback)$/u;

/** The revision statuses of a release that Helm finished, which a rollback can return to. */
const HELM_FINISHED = new Set(["deployed", "superseded"]);

/** A commit chart has no release version; an operator must establish one before switching forms. */
export function isMajorCutover(target: string, applied?: string, installed?: string): boolean {
	const normalized = installed?.startsWith("v") === true ? installed : `v${installed ?? ""}`;
	const installedRelease = RELEASE_TAG.test(normalized) ? normalized : undefined;
	const appliedRelease = applied !== undefined && RELEASE_TAG.test(applied) ? applied : undefined;
	if (
		installedRelease === undefined &&
		appliedRelease === undefined &&
		(installed !== undefined || applied !== undefined)
	) {
		throw new OperatorActionRequiredError(
			"A commit chart has no release version. Pause reconciliation, apply the verified target release through Database maintenance, then resume the timer. The next tick reads that chart's release version.",
		);
	}
	const targetMajor = releaseMajor(target);
	const previousReleases = [installedRelease, appliedRelease].filter(
		(version) => version !== undefined,
	);
	const previousMajors = previousReleases.map(releaseMajor);
	// A candidate of a major's first stable release is part of the release it precedes (ADR 0070: a host
	// on the last candidate still stops). Every other release of that major, a later candidate too, is
	// past the cutover. Crossing forward is the cutover; crossing back needs the database restore.
	const crossesCutover = (from: string, to: string) =>
		releaseMajor(from) === releaseMajor(to) && isMajorCandidate(from) && !isMajorCandidate(to);
	if (
		previousReleases.some((version) => crossesCutover(target, version)) ||
		previousMajors.some((major) => major > targetMajor)
	) {
		throw new OperatorActionRequiredError(MAJOR_DOWNGRADE_RECOVERY);
	}
	return (
		previousReleases.some((version) => crossesCutover(version, target)) ||
		previousMajors.some((major) => major !== targetMajor)
	);
}

/**
 * The heading of a migration-guide entry whose release cannot run beside the previous one. It repeats
 * STOP_EVERY_ROLE_HEADING of lib/migration-guide.ts, because that module needs packages that a host does not install.
 */
export const STOP_EVERY_ROLE = "#### 🔴 Stop every role";

/** A stop-every-role entry: the file that has it, which is the guide of the releases or a pending fragment, and its heading. */
export interface StopEntry {
	file: string;
	heading: string;
}

const RELEASED_GUIDE = "MIGRATION.md";
const PENDING_FRAGMENTS = ".migration";

/**
 * The stop-every-role entries that the target has and the source does not. `release:version` moves a fragment into
 * MIGRATION.md with its heading unchanged, so the heading identifies an entry, and a release that only moved it adds
 * nothing. A heading can repeat in a later release, so each occurrence counts.
 */
export function addedStops(
	target: readonly StopEntry[],
	source: readonly StopEntry[],
): StopEntry[] {
	const known = [...source];
	const unmatched = (
		entries: readonly StopEntry[],
		same: (entry: StopEntry, other: StopEntry) => boolean,
	) =>
		entries.filter((entry) => {
			const index = known.findIndex((other) => same(entry, other));
			if (index === -1) {
				return true;
			}
			known.splice(index, 1);
			return false;
		});
	const sameHeading = (entry: StopEntry, other: StopEntry) => entry.heading === other.heading;
	// The same file first: two fragments can have the same heading, and the one that is gone must stay unmatched.
	const elsewhere = unmatched(
		target,
		(entry, other) => sameHeading(entry, other) && entry.file === other.file,
	);
	return unmatched(elsewhere, sameHeading);
}

/**
 * The entries of the source that the target took back, as a revert does. A heading with new words is not one: its
 * fragment still has as many entries. The text of a release does not change, so the guide loses no heading that way.
 */
export function revertedStops(
	target: readonly StopEntry[],
	source: readonly StopEntry[],
): StopEntry[] {
	const entriesOf = (entries: readonly StopEntry[], file: string) =>
		entries.filter((entry) => entry.file === file).length;
	return addedStops(source, target).filter(
		({ file }) => file === RELEASED_GUIDE || entriesOf(target, file) < entriesOf(source, file),
	);
}

async function stopEntries(checkout: string, commit: string): Promise<StopEntry[]> {
	try {
		const found = await output(
			"git",
			[
				"grep",
				"--no-color",
				"--full-name",
				`^${STOP_EVERY_ROLE}`,
				commit,
				"--",
				RELEASED_GUIDE,
				PENDING_FRAGMENTS,
			],
			{ cwd: checkout },
		);
		return found
			.split("\n")
			.filter((line) => line !== "")
			.map((line) => {
				// Git writes `<commit>:<file>:<line>`.
				const entry = line.slice(commit.length + 1);
				const end = entry.indexOf(":");
				return { file: entry.slice(0, end), heading: entry.slice(end + 1) };
			});
	} catch (error) {
		// Git exits 1 when nothing matches, and higher when it cannot read the commit.
		if (error instanceof Error && "code" in error && error.code === 1) {
			return [];
		}
		throw error;
	}
}

/**
 * The stop entries of what a host ran, or undefined when its checkout does not have that source. The checkout follows
 * the tags of the releases that it has, with each fetch of deploy-state.
 */
async function sourceStops(checkout: string, source: string): Promise<StopEntry[] | undefined> {
	const readable =
		isTarget(source) &&
		(await succeeds("git", ["cat-file", "-e", `${source}^{commit}`], { cwd: checkout }));
	return readable ? stopEntries(checkout, source) : undefined;
}

/** The latest Helm revision, whatever its status. A revision that was cut off can have changed the database. */
interface InstalledRevision {
	status: string;
	version: string;
	/** The commit or the release tag that the revision's chart was built from. */
	source: string;
}

async function installedValues(settings: ChartSettings): Promise<Record<string, unknown>> {
	return asRecord(
		parseJson(
			await output(
				settings.helm,
				[
					"get",
					"values",
					settings.release,
					"--namespace",
					settings.namespace,
					"--all",
					"--output",
					"json",
				],
				{ signal: AbortSignal.timeout(120_000) },
			),
		),
		"installed Helm values",
	);
}

async function installedRevision(settings: ChartSettings): Promise<InstalledRevision | undefined> {
	const releases = asArray(
		parseJson(
			await output(
				settings.helm,
				[
					"list",
					"--filter",
					`^${settings.release}$`,
					"--namespace",
					settings.namespace,
					"--output",
					"json",
				],
				{ signal: AbortSignal.timeout(120_000) },
			),
		),
		"Helm releases",
	);
	const current = releases
		.map((entry) => asRecord(entry, "Helm release"))
		.find((entry) => entry.name === settings.release);
	if (current === undefined) {
		return undefined;
	}
	const version = asString(current.app_version, "installed app version");
	const values = await installedValues(settings);
	const { commit } = asRecord(values.release ?? {}, "installed release");
	return {
		status: asString(current.status, "Helm release status"),
		version,
		source:
			typeof commit === "string" && isCommit(commit) ? commit : `v${version.replace(/^v/u, "")}`,
	};
}

/**
 * Whether a stop-every-role entry separates the target from what the host ran. The applied record names the last
 * release that succeeded, and the Helm revision can be a later one that failed, so both count. A source that nothing
 * names or that cannot be read counts as none of the entries: an upgrade that did not need the stop costs a window, and
 * a rollback across one damages the data.
 *
 * A target that took back an entry of the installed revision is a return across the stop, and only the operator can
 * make the database fit it.
 */
async function crossesStop(
	config: HostConfig,
	target: string,
	applied: AppliedState | undefined,
	installed: InstalledRevision | undefined,
	recovery: string,
): Promise<boolean> {
	// A first install has no previous workloads.
	if (installed === undefined || installed.status === "pending-install") {
		return false;
	}
	const listed = (entries: readonly StopEntry[]) =>
		entries.map(({ heading }) => heading).join("\n");
	const entries = await stopEntries(config.checkout, target);
	const running = (await sourceStops(config.checkout, installed.source)) ?? [];
	const reverted = revertedStops(entries, running);
	if (reverted.length > 0) {
		throw new OperatorActionRequiredError(
			`The installed ${installed.source} stops every role for a change that ${target} does not have:\n${listed(reverted)}\nThe installed revision can already have changed the database. Pause with \`systemctl stop hephaestus-reconcile.timer\`, then follow ${recovery} before retrying.`,
		);
	}
	let recorded: StopEntry[] = [];
	if (applied !== undefined) {
		recorded = (await sourceStops(config.checkout, applied.commit ?? applied.release)) ?? [];
	} else if (installed.status === "deployed") {
		recorded = running;
	}
	const added = [recorded, running]
		.map((source) => addedStops(entries, source))
		.find((found) => found.length > 0);
	if (added === undefined) {
		return false;
	}
	console.log(
		`${target} stops every role for a new change, so a failure is not rolled back:\n${listed(added)}`,
	);
	return true;
}

function matchesChartValues(
	actual: Record<string, unknown>,
	expected: Record<string, unknown>,
): boolean {
	return ["release", "images"].every((key) => {
		const current = asRecord(actual[key] ?? {}, `installed ${key}`);
		const target = asRecord(expected[key], `verified ${key}`);
		return (
			Object.keys(current).length === Object.keys(target).length &&
			Object.entries(target).every(([name, value]) => current[name] === value)
		);
	});
}

/**
 * Whether the installed values hold every server stopped for a stopped upgrade. A chart with
 * `server.stopped` states it there, and `server.replicas` stays the capacity. `helm get values --all`
 * includes the chart's defaults, so the key is present whenever the installed chart has it.
 *
 * A chart without the key (1.0.0-rc.8 and earlier) stops the servers with `server.replicas: 0`. This
 * tooling meets such a chart only when an operator installed it by hand on that host
 * (docs/admin/pull-based-deployment.mdx § Install newer reconciler tooling).
 */
export function writersStopped(server: Readonly<Record<string, unknown>>): boolean {
	if ("stopped" in server) {
		return server.stopped === true;
	}
	return server.replicas === 0;
}

async function checkStoppedUpgrade(
	settings: ChartSettings,
	imagesFile: string,
	status: string | undefined,
): Promise<"ready" | "applied"> {
	const values = await installedValues(settings);
	const pinnedValues = await readFile(imagesFile, "utf8");
	const expected = asRecord(
		parseJson(pinnedValues.replace(/^#.*\n/u, "")),
		"verified chart values",
	);
	if (status === "failed") {
		throw new OperatorActionRequiredError(
			`Helm marked ${settings.release} failed. Pause reconciliation with \`systemctl stop hephaestus-reconcile.timer\`, inspect \`helm history ${settings.release} --namespace ${settings.namespace}\`, then follow https://docs.hephaestus.build/admin/pull-based-deployment#recover-a-stopped-cutover before retrying.`,
		);
	}
	// Helm can finish before applied.json is renamed. Resume only the verified target, already
	// deployed; an operator can already have changed its server count before this tick.
	if (status === "deployed" && matchesChartValues(values, expected)) {
		return "applied";
	}
	if (!writersStopped(asRecord(values.server, "server values"))) {
		throw new OperatorActionRequiredError(
			"This upgrade requires stopped writers: it changes the major release, or its migration guide has a new entry that starts with Stop every role. Pause reconciliation and complete phase 1 of Database maintenance before promoting the next chart: set `server.stopped=true`, or `server.replicas=0` on a chart without `server.stopped`.",
		);
	}
	const sandbox = asRecord(values.sandbox, "sandbox values");
	const sandboxNamespace = asString(sandbox.namespace, "sandbox namespace");
	if (
		!KUBERNETES_NAME.test(sandboxNamespace) &&
		!(sandbox.enabled === false && sandboxNamespace === "")
	) {
		throw new Error("installed chart has no valid sandbox namespace");
	}
	await waitForServersGone(settings, 100);
	if (sandboxNamespace !== "") {
		// A source release from before agent-sandbox can have Jobs but no SandboxClaim API yet.
		const resources = await output(
			"kubectl",
			["api-resources", "--api-group=extensions.agents.x-k8s.io", "--output=name"],
			{ signal: AbortSignal.timeout(120_000) },
		);
		if (resources.split(/\s+/u).includes("sandboxclaims.extensions.agents.x-k8s.io")) {
			await output(
				"kubectl",
				[
					"delete",
					"sandboxclaims.extensions.agents.x-k8s.io",
					"--namespace",
					sandboxNamespace,
					"--selector",
					"hephaestus.build/sandbox-id",
					"--cascade=foreground",
					"--wait=true",
					"--ignore-not-found",
					"--timeout=100s",
				],
				{ signal: AbortSignal.timeout(120_000) },
			);
		}
		// The source release can leave legacy review or conversation Jobs after its servers stop.
		await output(
			"kubectl",
			[
				"delete",
				"jobs",
				"--namespace",
				sandboxNamespace,
				"--selector",
				"app.kubernetes.io/part-of=hephaestus",
				"--cascade=foreground",
				"--wait=true",
				"--ignore-not-found",
				"--timeout=100s",
			],
			{ signal: AbortSignal.timeout(120_000) },
		);
		await output(
			"kubectl",
			["wait", "--for=delete", "pods", "--namespace", sandboxNamespace, "--all", "--timeout=100s"],
			{ signal: AbortSignal.timeout(120_000) },
		);
	}
	for (const namespace of new Set(
		[settings.namespace, sandboxNamespace].filter((name) => name !== ""),
	)) {
		const resources = asRecord(
			parseJson(
				await output(
					"kubectl",
					["get", "pods,jobs", "--namespace", namespace, "--output", "json"],
					{ signal: AbortSignal.timeout(120_000) },
				),
			),
			"namespace workloads",
		);
		for (const resource of asArray(resources.items, "workloads")) {
			const labels = asRecord(
				asRecord(asRecord(resource, "workload").metadata, "workload metadata").labels ?? {},
				"workload labels",
			);
			if (
				namespace === sandboxNamespace ||
				(labels["app.kubernetes.io/instance"] === settings.release &&
					labels["app.kubernetes.io/component"] === "server")
			) {
				throw new OperatorActionRequiredError(
					"Wait for the server and sandbox Pods and Jobs to be removed before the stopped upgrade.",
				);
			}
		}
	}
	return "ready";
}

/**
 * Helm leaves a release in a pending status when its upgrade was killed, by the unit's timeout, a
 * reboot or a power cut, and then refuses every later upgrade. Rolling back to the newest revision
 * that Helm finished ends that state, so the tick that follows a cut-off upgrade repairs it. The
 * revision before the stuck one can be a failed upgrade, so the rollback names its target. A release
 * with no finished revision, such as a cut-off first install, has nothing to return to; only
 * removing the release ends that state.
 */
async function recoverPendingRelease(
	config: HostConfig,
	settings: ChartSettings,
	rollback: boolean,
	recovery: string,
): Promise<void> {
	let status: string;
	try {
		const info = asRecord(
			parseJson(
				await output(
					settings.helm,
					["status", settings.release, "--namespace", settings.namespace, "--output", "json"],
					{ signal: AbortSignal.timeout(120_000) },
				),
			),
			"helm status",
		);
		status = asString(asRecord(info.info, "helm status info").status, "helm status");
	} catch {
		// No release yet, or a cluster Helm cannot read: the upgrade itself reports either.
		return;
	}
	if (!HELM_PENDING.test(status)) {
		return;
	}
	if (!rollback) {
		throw new OperatorActionRequiredError(
			`Helm left ${settings.release} in ${status}. Pause with \`systemctl stop hephaestus-reconcile.timer\`, inspect \`helm history ${settings.release} --namespace ${settings.namespace}\`, then follow ${recovery} before retrying. Automatic rollback cannot restore a migration.`,
		);
	}
	const history = asArray(
		parseJson(
			await output(
				settings.helm,
				["history", settings.release, "--namespace", settings.namespace, "--output", "json"],
				{ signal: AbortSignal.timeout(120_000) },
			),
		),
		"helm history",
	);
	const finished = history
		.map((entry) => asRecord(entry, "helm history entry"))
		.filter((entry) => HELM_FINISHED.has(asString(entry.status, "helm history status")))
		.map((entry) => entry.revision)
		.filter((value): value is number => Number.isSafeInteger(value));
	if (finished.length === 0) {
		throw new Error(
			`Helm left ${settings.release} in ${status} with no finished revision to return to. Run \`helm uninstall ${settings.release} --namespace ${settings.namespace}\`; the next tick installs it again.`,
		);
	}
	const target = Math.max(...finished);
	console.log(
		`Rolling back ${settings.release} to revision ${target}: an earlier upgrade stopped in ${status}`,
	);
	await run(
		settings.helm,
		[
			"rollback",
			settings.release,
			String(target),
			"--namespace",
			settings.namespace,
			"--wait",
			"--timeout",
			`${config.waitTimeoutSeconds}s`,
		],
		{ stdin: "ignore", signal: AbortSignal.timeout((config.waitTimeoutSeconds + 60) * 1000) },
	);
}

/** A replica count of zero does not mean that a terminating server finished its drain. */
async function waitForServersGone(settings: ChartSettings, seconds: number): Promise<void> {
	await output(
		"kubectl",
		[
			"wait",
			"--for=delete",
			"pods",
			"--namespace",
			settings.namespace,
			"--selector",
			`app.kubernetes.io/instance=${settings.release},app.kubernetes.io/component=server`,
			`--timeout=${seconds}s`,
		],
		{ signal: AbortSignal.timeout((seconds + 20) * 1000) },
	);
}

/**
 * Stops the servers of the revision that runs before a commit with a new stop-every-role entry. Helm takes the values
 * of `--reuse-values` from the newest revision that succeeded, so only that revision's own chart fits them.
 */
async function stopServers(
	config: HostConfig,
	settings: ChartSettings,
	installed: InstalledRevision,
): Promise<void> {
	const values = await installedValues(settings);
	const stopped = writersStopped(asRecord(values.server, "server values"));
	if (installed.status !== "deployed" && !stopped) {
		// Its chart does not fit the values that Helm would reuse, and the target can be its repair.
		console.log(`The upgrade to ${installed.source} failed, so its servers are not stopped first`);
		return;
	}
	// A stop that failed states stopped servers that can still run.
	if (installed.status !== "deployed" || !stopped) {
		if (
			!(await succeeds("git", ["cat-file", "-e", `${installed.source}^{commit}`], {
				cwd: config.checkout,
			}))
		) {
			throw new OperatorActionRequiredError(
				`This upgrade must stop the servers first, but ${config.checkout} does not have the installed ${installed.source}. Apply the installed chart with \`server.stopped=true\` and \`migration.enabled=false\`. The next tick then continues.`,
			);
		}
		const commit = await revision(config.checkout, installed.source);
		const { tree } = await ensureReleaseTree(
			config.checkout,
			releasesDirectory(config),
			commit,
			commit,
		);
		console.log(`Stopping the servers of ${installed.source}`);
		// No `--wait`: another workload that is not ready must not keep the target from repairing it.
		await run(
			settings.helm,
			[
				"upgrade",
				settings.release,
				path.join(tree, "deploy/chart/hephaestus"),
				"--namespace",
				settings.namespace,
				"--reuse-values",
				"--set",
				"server.stopped=true,migration.enabled=false",
			],
			{ stdin: "ignore", signal: AbortSignal.timeout(10 * 60 * 1000) },
		);
	}
	await waitForServersGone(settings, config.waitTimeoutSeconds);
}

async function pruneChartFiles(
	directory: string,
	release: string,
	previous: string | undefined,
): Promise<void> {
	// The previous release's file stays for a manual rollback, as its tree does.
	const kept = new Set(
		[release, previous ?? release].flatMap((name) => [
			`${name}.images.yaml`,
			...(RELEASE_TAG.test(name) ? [chartPackageName(name)] : []),
		]),
	);
	for (const entry of await readdir(directory)) {
		if ((entry.endsWith(".images.yaml") || entry.endsWith(".tgz")) && !kept.has(entry)) {
			await rm(path.join(directory, entry), { force: true });
		}
	}
}

/**
 * Apply the verified release package or a commit chart. A stopped upgrade, which a new major or a new
 * stop-every-role entry needs, waits for stopped writers and starts the server alone. It has no automatic
 * rollback onto a schema, or onto indexes of another glibc, that the previous release cannot use.
 *
 * A host that follows commits takes each such entry as it merges, so it stops its own servers first.
 */
async function applyChart(
	config: HostConfig,
	settings: ChartSettings,
	release: string,
	previous: string | undefined,
	releaseTree: string,
	lockEnv: string,
	packaged?: string,
	applied?: AppliedState,
): Promise<void> {
	let values: ChartValues | undefined;
	if (packaged === undefined) {
		const inventory = parseInventory(
			await readJsonFile(path.join(releaseTree, "security/release-images.json")),
		);
		const schema = asRecord(
			await readJsonFile(path.join(releaseTree, "deploy/chart/hephaestus/values.schema.json")),
			"chart schema",
		);
		const properties = asRecord(schema.properties, "chart properties");
		const images = asRecord(properties.images, "chart images");
		// Older inventories include scan-only images. Only the target chart's own image keys run.
		const imageNames = Object.keys(asRecord(images.properties, "chart image properties"));
		values = commitChartValues(
			lockedImages(lockEnv),
			inventory,
			lockedReleaseCommit(lockEnv),
			imageNames,
		);
	}
	const profiles = await profileFiles(settings, releaseTree);
	const directory = path.join(config.stateDirectory, "chart");
	await mkdir(directory, { recursive: true });
	const imagesFile = path.join(directory, `${release}.images.yaml`);
	if (values !== undefined) {
		await writeAtomic(imagesFile, renderChartValues(values));
	}
	const installed = await installedRevision(settings);
	const recovery = `https://docs.hephaestus.build/admin/pull-based-deployment#${packaged === undefined ? "recover-a-host-that-follows-commits" : "recover-a-stopped-cutover"}`;
	const major =
		packaged !== undefined && isMajorCutover(release, applied?.release, installed?.version);
	const rollback = !(await crossesStop(config, release, applied, installed, recovery)) && !major;
	const stopped = packaged !== undefined && !rollback;
	await recoverPendingRelease(
		config,
		settings,
		rollback && (packaged === undefined || applied !== undefined),
		recovery,
	);
	if (
		stopped &&
		(await checkStoppedUpgrade(settings, imagesFile, installed?.status)) === "applied"
	) {
		console.log(`Helm already deployed ${release}; completing its record and tooling adoption`);
		return;
	}
	if (packaged === undefined && !rollback && installed !== undefined) {
		await stopServers(config, settings, installed);
	}
	await run(
		settings.helm,
		[
			...helmArguments(
				settings,
				releaseTree,
				profiles,
				imagesFile,
				siteValuesPath(config),
				config.waitTimeoutSeconds,
				packaged,
				rollback,
			),
			// The target starts its servers at the capacity of the site values.
			...(stopped ? ["--set", "server.stopped=false"] : []),
		],
		{
			cwd: releaseTree,
			stdin: "ignore",
			signal: AbortSignal.timeout((config.waitTimeoutSeconds * 2 + 60) * 1000),
		},
	);
	await pruneChartFiles(directory, release, previous);
}

const DAY_SECONDS = 24 * 60 * 60;

/**
 * Whether the two commits carry committer dates in the same UTC day. Bucketing the commits rather
 * than reading a clock keeps the answer the same on every tick and on every host, so a run that is
 * retried does not decide differently from the one before it. A commit the checkout does not have
 * answers no, which is the direction that applies the channel.
 */
async function sameDay(checkout: string, previous: string, target: string): Promise<boolean> {
	let stamps: number[];
	try {
		// One lookup per commit: `git show` prints a revision named twice only once.
		const shown = await Promise.all(
			[previous, target].map(async (commit) =>
				output("git", ["show", "--no-patch", "--format=%ct", commit], { cwd: checkout }),
			),
		);
		stamps = shown.flatMap((stamp) => stamp.trim().split("\n")).map(Number);
	} catch {
		return false;
	}
	const [before, after] = stamps;
	if (stamps.length !== 2 || before === undefined || after === undefined) {
		return false;
	}
	if (!Number.isSafeInteger(before) || !Number.isSafeInteger(after)) {
		return false;
	}
	return Math.floor(before / DAY_SECONDS) === Math.floor(after / DAY_SECONDS);
}

/**
 * `carryPostgresImage` with what this host knows: the lock it wrote for the applied release, which
 * is its own record of the pins it verified and ran, and git's word on the two commits.
 *
 * CI rebuilds the PostgreSQL image whenever `POSTGRES_IMAGE_INPUTS` changed, and on top of that
 * unconditionally for every push to the default branch. The host takes the first rebuild the commit
 * it is applying earned, and the unconditional one once a day rather than on every apply — so the
 * `apt-get upgrade` the image exists to run reaches a following host within a day of the push that
 * built it, instead of the host freezing on one digest between changes to the image's own tree.
 * `refresh` is the operator asking for the channel's pin before either of those says so.
 */
export async function commitImages(
	checkout: string,
	lockDirectory: string,
	applied: AppliedState | undefined,
	releaseCommit: string,
	images: Readonly<Record<string, string>>,
	refresh = false,
): Promise<Readonly<Record<string, string>>> {
	if (applied === undefined || refresh) {
		return images;
	}
	const previous = appliedCommit(applied);
	if (previous === undefined) {
		return images;
	}
	let appliedLockEnv: string | undefined;
	try {
		appliedLockEnv = await readFile(path.join(lockDirectory, `${applied.release}.env`), "utf8");
	} catch (error) {
		if (!(error instanceof Error && "code" in error && error.code === "ENOENT")) {
			throw error;
		}
	}
	// `--quiet` exits 0 only when nothing under the paths differs. A commit the checkout does not have
	// fails it too, and that reads as changed: when the host cannot tell, it runs what the channel
	// names rather than keep an image on a guess.
	const unchanged = await succeeds(
		"git",
		["diff", "--quiet", previous, releaseCommit, "--", ...POSTGRES_IMAGE_INPUTS],
		{ cwd: checkout },
	);
	const rebuilt = !unchanged || !(await sameDay(checkout, previous, releaseCommit));
	return carryPostgresImage(images, appliedLockEnv, rebuilt);
}

/**
 * Advance the verifier and its units only along their source history. Runtime rollback and recovery
 * from applied.json cannot undo a newer verifier that knows the next image contract. A tree that
 * predates the tooling link is never adopted. Each step is idempotent after an interrupted apply.
 */
async function followTooling(
	config: HostConfig,
	tree: string,
	unitsDirectory: string,
): Promise<boolean> {
	if (!(await carriesToolingLink(tree))) {
		console.log(`Keeping the current tooling: ${tree} predates the tooling link`);
		return false;
	}
	const installedTree = await realpath(config.tooling);
	const installedCommit = await revision(installedTree, "HEAD");
	const candidateCommit = await revision(tree, "HEAD");
	if (
		installedCommit !== candidateCommit &&
		!(await succeeds("git", ["merge-base", "--is-ancestor", installedCommit, candidateCommit], {
			cwd: config.checkout,
		}))
	) {
		console.log(
			`Keeping reconciler tooling at ${installedCommit}: ${candidateCommit} does not advance it`,
		);
		return false;
	}
	const changed = await syncUnits(tree, unitsDirectory);
	if (changed.length > 0) {
		console.log(`Updated ${changed.join(", ")}`);
	}
	// systemd itself knows whether the units it loaded match the files, so a tick that stopped
	// between writing a unit and reloading is finished by the next one.
	const stale = await output(
		"systemctl",
		["show", "--property=NeedDaemonReload", "--value", ...UNIT_FILES],
		{ signal: AbortSignal.timeout(120_000) },
	);
	if (stale.split("\n").includes("yes")) {
		await run("systemctl", ["daemon-reload"], { signal: AbortSignal.timeout(120_000) });
	}
	return adoptTooling(config.tooling, tree);
}

function releasesDirectory(config: HostConfig): string {
	return path.join(config.stateDirectory, "releases");
}

function locksDirectory(config: HostConfig): string {
	return path.join(config.stateDirectory, "release-locks");
}

/** The accepted source commit a record names: kept since it was recorded, or the release itself. */
export function appliedCommit(applied: AppliedState): string | undefined {
	return applied.commit ?? (isCommit(applied.release) ? applied.release : undefined);
}

/**
 * The worktree for `release` under `releases`, created at `commit` when it is missing and checked
 * either way: its HEAD is that commit and no tracked file differs. The commit is what was accepted,
 * never re-read from a tag, so a moved tag changes nothing. `--force` twice lets git recreate a path
 * it still has registered — even locked — after someone deleted the directory.
 */
export async function ensureReleaseTree(
	checkout: string,
	releases: string,
	release: string,
	commit: string,
): Promise<{ tree: string; commit: string }> {
	const tree = path.join(releases, release);
	if (await isDirectory(tree)) {
		const head = await revision(tree, "HEAD");
		if (head !== commit) {
			throw new Error(`${tree} is at ${head}, not the ${commit} accepted for ${release}`);
		}
	} else {
		await run(
			"git",
			["worktree", "add", "--detach", "--force", "--force", "--quiet", tree, commit],
			{
				cwd: checkout,
			},
		);
	}
	// Only tracked files define the source identity. Local operator files stay in place.
	const changes = await output("git", ["status", "--porcelain=v1", "--untracked-files=no"], {
		cwd: tree,
	});
	if (changes) {
		throw new Error(`${tree} differs from ${release}`);
	}
	return { tree, commit };
}

/**
 * Removes the release trees nothing needs after an apply, then the lock of every release left without
 * a tree. Kept are the releases in `kept`, the tree the tooling link names, a tree locked with
 * `git worktree lock` — how anything else working in a tree says so — and a tree holding anything its
 * release does not, such as ignored local operator files. Untracked kubectl discovery cache is
 * disposable and removed before that check. The check includes ignored files because
 * `git worktree remove` can delete them without force. The next apply finishes an interrupted prune.
 */
async function pruneReleases(
	config: HostConfig,
	kept: readonly (string | undefined)[],
): Promise<void> {
	// A tree deleted by hand leaves its registration behind, and `remove` cannot act on that.
	await run("git", ["worktree", "prune"], { cwd: config.checkout });
	// Git lists resolved paths, so the directory is resolved too.
	const releases = await realpath(releasesDirectory(config));
	const remaining = new Set(kept);
	const tooling = await realpath(config.tooling);
	if (path.dirname(tooling) === releases) {
		remaining.add(path.basename(tooling));
	}
	const listing = await output("git", ["worktree", "list", "--porcelain", "-z"], {
		cwd: config.checkout,
	});
	for (const record of listing.split("\0\0")) {
		const lines = record.split("\0");
		const tree = lines.find((line) => line.startsWith("worktree "))?.slice("worktree ".length);
		if (tree === undefined || path.dirname(tree) !== releases) {
			continue;
		}
		const release = path.basename(tree);
		if (remaining.has(release)) {
			continue;
		}
		const lock = lines.find((line) => line === "locked" || line.startsWith("locked "));
		if (lock === undefined) {
			// kubectl discovery data is disposable. Git keeps tracked files and does not follow symlinks.
			await succeeds("git", ["clean", "-fdx", "--", ".kube/cache"], {
				cwd: tree,
				stdout: "ignore",
			});
		}
		const reason = (
			lock ?? (await output("git", ["status", "--porcelain=v1", "--ignored"], { cwd: tree }))
		).trimEnd();
		if (reason) {
			console.log(`Keeping ${tree}: ${reason.replaceAll("\n", ", ")}`);
			remaining.add(release);
			continue;
		}
		// Never forced, so git still refuses a tree locked or given an untracked file since the check.
		await run("git", ["worktree", "remove", tree], { cwd: config.checkout });
		console.log(`Removed ${tree}`);
	}
	const locks = locksDirectory(config);
	for (const file of await readdir(locks)) {
		const { name, ext } = path.parse(file);
		if (ext === ".env" && isTarget(name) && !remaining.has(name)) {
			await rm(path.join(locks, file));
			console.log(`Removed ${path.join(locks, file)}`);
		}
	}
}

/** Unlike `existsSync`, this reports a lookup that failed for any reason other than absence. */
async function isDirectory(candidate: string): Promise<boolean> {
	try {
		const stats = await stat(candidate);
		return stats.isDirectory();
	} catch (error) {
		if (error instanceof Error && "code" in error && error.code === "ENOENT") {
			return false;
		}
		throw error;
	}
}

/** Whether a tree's own unit starts the reconciler through the tooling link, i.e. carries this model. */
export async function carriesToolingLink(tree: string): Promise<boolean> {
	let unit: string;
	try {
		unit = await readFile(path.join(tree, "deploy/reconcile", UNIT_FILES[0]), "utf8");
	} catch (error) {
		if (error instanceof Error && "code" in error && error.code === "ENOENT") {
			return false;
		}
		throw error;
	}
	return /^ExecStart=.*\/var\/lib\/hephaestus\/tooling\//mu.test(unit);
}

/**
 * Moves the tooling link to `tree` in one rename, so a failure leaves the current tooling in place,
 * and reports whether it moved.
 */
export async function adoptTooling(link: string, tree: string): Promise<boolean> {
	if ((await readlink(link).catch(() => undefined)) === tree) {
		return false;
	}
	const staged = `${link}.next`;
	await rm(staged, { force: true });
	await symlink(tree, staged);
	await rename(staged, link);
	return true;
}

/**
 * Brings the units systemd reads to the copies in `tree` and returns the names it rewrote. They are
 * copies rather than links because systemd needs them on the root filesystem at boot, and each is
 * replaced by one rename, which also retires a link an earlier install may have left.
 */
export async function syncUnits(tree: string, unitsDirectory: string): Promise<string[]> {
	const changed: string[] = [];
	const contents = await Promise.all(
		UNIT_FILES.map(async (name) => ({
			name,
			wanted: await readFile(path.join(tree, "deploy/reconcile", name), "utf8"),
		})),
	);
	for (const { name, wanted } of contents) {
		const unit = path.join(unitsDirectory, name);
		const installed = await lstat(unit).catch(() => undefined);
		if (installed && !installed.isSymbolicLink() && (await readFile(unit, "utf8")) === wanted) {
			continue;
		}
		await writeAtomic(unit, wanted);
		changed.push(name);
	}
	return changed;
}

/** Without a series on failure, a broken reconcile is indistinguishable from a host running none. */
async function reportFailure(): Promise<void> {
	const metricsFile = process.env.HEPHAESTUS_METRICS_FILE;
	const channel = process.env.HEPHAESTUS_CHANNEL;
	if (!isSet(metricsFile) || !isSet(channel)) {
		return;
	}
	const applied = await readApplied(
		path.join(process.env.STATE_DIRECTORY ?? "/var/lib/hephaestus", "applied.json"),
	);
	await writeAtomic(
		metricsFile,
		renderMetrics({
			channel,
			release: applied?.release ?? "none",
			commit: applied?.channelCommit ?? "none",
			success: false,
			now: new Date(),
			lastSuccessAt: applied ? new Date(applied.appliedAt) : undefined,
			// Pending is a fact about the record, so a failed run must not read as the apply that ends it.
			toolingPending: applied !== undefined && appliedCommit(applied) === undefined,
		}),
	);
}

// The unit runs this file through the tooling link, and `process.argv[1]` keeps that path while
// `import.meta.filename` is the resolved one; only `import.meta.main` compares nothing.
if (import.meta.main) {
	try {
		await main();
	} catch (error) {
		// An unwritable metric must not replace the error that caused the failure.
		await reportFailure().catch(() => undefined);
		// A host waiting to be promoted is a state an operator resolves, not a defect: the journal
		// gets the sentence that says what to do. Everything else keeps its stack, because a stack is
		// what a defect is diagnosed from.
		if (error instanceof OperatorActionRequiredError) {
			console.error(error.message);
			process.exitCode = 1;
		} else {
			throw error;
		}
	}
}
