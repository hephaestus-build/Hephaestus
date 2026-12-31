import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
	existsSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	rmSync,
	statSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import { asRecord, isRecord, parseJson } from "./lib/json.ts";
import { bounded, howItEnded } from "./lib/process.ts";

const SCRIPT = fileURLToPath(new URL("../deploy/platform/hephaestus-keys.sh", import.meta.url));
const STORAGE = {
	HEPHAESTUS_RUNTIME_MODEL_BINDINGS: '{"test":{}}',
	HEPHAESTUS_RUNTIME_WORKERD_CLUSTER_BUCKET: "test-1-value",
	HEPHAESTUS_RUNTIME_WORKERD_CLUSTER_KEY: "test-2-value",
	HEPHAESTUS_RUNTIME_AWS_ENDPOINT_URL_S3: "test-3-value",
	HEPHAESTUS_RUNTIME_AWS_REGION: "test-4-value",
	HEPHAESTUS_RUNTIME_AWS_ACCESS_KEY_ID: "test-5-value",
	HEPHAESTUS_RUNTIME_AWS_SECRET_ACCESS_KEY: "test-6-value",
	HEPHAESTUS_EVIDENCE_BUCKET: "test-7-value",
	HEPHAESTUS_EVIDENCE_ENDPOINT: "test-8-value",
	HEPHAESTUS_EVIDENCE_REGION: "test-9-value",
	HEPHAESTUS_EVIDENCE_ACCESS_KEY: "test-10-value",
	HEPHAESTUS_EVIDENCE_SECRET_KEY: "test-11-value",
};
const GENERATED = [
	"HEPHAESTUS_RUNTIME_TOKEN",
	"DATABASE_ADMIN_PASSWORD",
	"DATABASE_ADMIN_USERNAME",
	"DATABASE_APP_PASSWORD",
	"DATABASE_OWNER_PASSWORD",
	"HEPHAESTUS_AUTH_STATE_COOKIE_KEY",
	"HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY",
	"HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY",
	"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
	"HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY",
	"GITHUB_WEBHOOK_SECRET",
];
const byName = (a: string, b: string) => a.localeCompare(b);
// The script needs jq, as the one-host installer does; CI's runners have it.
const needsJq = spawnSync("jq", ["--version"]).status === 0 ? false : "needs jq";
const skip = process.platform === "win32" ? "the script supports Linux and macOS hosts" : needsJq;

/** The path of a tool, for a stand-in that takes its name on PATH. */
const realTool = (tool: string) =>
	skip === false
		? spawnSync("sh", ["-c", `command -v ${tool}`], { encoding: "utf8" }).stdout.trim()
		: tool;

/**
 * A kubectl that keeps one Secret and the PostgreSQL volume in a JSON file, for the commands that
 * hephaestus-keys.sh runs. It logs each argument list, so a test can prove that no value reached one.
 * FAKE_FAIL makes every call fail, as an unreachable API server does.
 */
const FAKE_KUBECTL = String.raw`#!/bin/sh
set -eu
if [ -n "$FAKE_FAIL" ]; then
	echo "error: the server is unreachable" >&2
	exit 1
fi
for argument; do printf '"%s",' "$argument"; done >>"$FAKE_LOG"
echo >>"$FAKE_LOG"
file=
previous=
for argument; do
	case $argument in --from-env-file=*) file=$(printf '%s' "$argument" | cut -d= -f2-) ;; esac
	if [ "$previous" = --patch-file ]; then file=$argument; fi
	previous=$argument
done
# The script can run with a jq that acts as on Windows. The API server uses the real one.
state() { "${realTool("jq")}" "$@" "$FAKE_STATE"; }
save() {
	state "$@" >"$FAKE_STATE.new"
	mv "$FAKE_STATE.new" "$FAKE_STATE"
}
case " $* " in
*" rollout "*)
	# A restart only needs to be logged: the tests read the log. A rollout status fails for a Deployment
	# that the state names as unready.
	case " $* " in *" status "*) ;; *) exit 0 ;; esac
	for name in $(state -r '.unready // [] | .[]'); do
		case " $* " in *"/hephaestus-$name "*) exit 1 ;; esac
	done
	;;
*" deployment "*)
	# Each role has one Deployment unless the state names others.
	role=$(printf '%s\n' "$*" | sed 's/.*component=\([A-Za-z0-9_-]*\).*/\1/')
	case " $* " in
	*" json "*)
		state --arg role "$role" '
			{
				replicas: (.replicas // 1),
				template: {spec: {containers: [{env: (.serverReads // ["GITHUB_WEBHOOK_SECRET"] | map({name: .}))}]}}
			} as $spec |
			{items: ((.deployments // {server: ["server"]})[$role] // [] | map({metadata: {name: "hephaestus-\(.)"}, spec: $spec}))}'
		;;
	*)
		state -r --arg role "$role" '
			(.deployments // {server: ["server"]})[$role] // [] | .[] | "deployment.apps/hephaestus-\(.)"'
		;;
	esac
	;;
*" pvc "*)
	state -r 'select(.volume) | "persistentvolumeclaim/data-hephaestus-postgresql-0"'
	;;
*" get "*" json "*)
	state 'select(.secret) | {metadata: {resourceVersion: "7"}, data: .secret}'
	;;
*" create "*)
	# kubectl reads each line of an env file as KEY=VALUE, and keeps quotes and "#" in the value.
	save --rawfile env "$file" '
		.secret = ($env | split("\n") | map(select(. != "") | index("=") as $at |
			{(.[:$at]): (.[$at + 1:] | @base64)}) | add // {})'
	;;
*" patch "*)
	# As the API does, a patch without a version overwrites.
	if ! state -e --slurpfile patch "$file" '
		$patch[0].metadata.resourceVersion as $seen | $seen == null or $seen == (.resourceVersion // "7")' >/dev/null; then
		echo "error: the object has been modified" >&2
		exit 1
	fi
	save --slurpfile patch "$file" '
		reduce ($patch[0].data // {} | to_entries[]) as $entry (.;
			if $entry.value == null then del(.secret[$entry.key]) else .secret[$entry.key] = $entry.value end) |
		reduce ($patch[0].stringData // {} | to_entries[]) as $entry (.;
			.secret[$entry.key] = ($entry.value | @base64))'
	;;
*) exit 2 ;;
esac
`;

/**
 * Programs that the script and the fake kubectl start, such as openssl and jq. A timed-out run is
 * killed, but a child that hangs outlives it, so the programs still running name the one that hung.
 * The listing prints no arguments.
 */
const SCRIPT_PROGRAMS = /[/ ](?:openssl|jq|grep|tr|sed|sh|bash|dash|env|mktemp|printenv)\s*$/u;

function stillRunning(): string {
	const listing = spawnSync("ps", ["-eo", "pid,ppid,etime,comm"], {
		encoding: "utf8",
		timeout: 5000,
	});
	if (listing.error !== undefined || listing.status !== 0) {
		return `(ps failed: ${listing.error?.message ?? `ended with ${String(listing.status ?? listing.signal)}`})\n`;
	}
	const lines = listing.stdout.split("\n").filter((line) => SCRIPT_PROGRAMS.test(line));
	return lines.length > 0 ? `${lines.join("\n")}\n` : "(none)\n";
}

interface Cluster {
	secret?: Record<string, string>;
	volume?: boolean;
	/** The Deployment names per role; one per role when absent. */
	deployments?: Record<string, string[]>;
	/** The variables of the server Deployment; those of this release when absent. */
	serverReads?: string[];
	replicas?: number;
	/** The version of the Secret that the API server holds, when another writer changed it during the run. */
	resourceVersion?: string;
	/** The Deployments whose rollout does not finish. */
	unready?: string[];
}

interface Run {
	cluster?: Cluster;
	args?: string[];
	env?: Record<string, string>;
	/** Commands that shadow the real ones, such as a failing openssl. */
	tools?: Record<string, string>;
}

function run({ cluster = {}, args = [], env = {}, tools = {} }: Run = {}) {
	const directory = mkdtempSync(path.join(tmpdir(), "heph-keys-"));
	try {
		const bin = path.join(directory, "bin");
		mkdirSync(bin);
		for (const [name, body] of Object.entries({ kubectl: FAKE_KUBECTL, ...tools })) {
			writeFileSync(path.join(bin, name), body, { mode: 0o755 });
		}
		const statePath = path.join(directory, "state.json");
		const logPath = path.join(directory, "kubectl.log");
		writeFileSync(statePath, JSON.stringify(cluster));
		writeFileSync(logPath, "");
		const started = performance.now();
		const result = spawnSync("sh", [SCRIPT, ...args], {
			encoding: "utf8",
			// SIGKILL: the script traps TERM, and sh runs a trap only after its current child ends.
			...bounded(30_000),
			env: {
				PATH: `${bin}${path.delimiter}${process.env.PATH ?? ""}`,
				FAKE_STATE: statePath,
				FAKE_LOG: logPath,
				FAKE_FAIL: "",
				...STORAGE,
				...env,
			},
		});
		const argv = readFileSync(logPath, "utf8");
		// A run that ends without an exit code fails only with "null !== 0". Its time and the kubectl calls it
		// made show where it stopped.
		if (result.status === null) {
			throw new Error(
				`hephaestus-keys.sh ${howItEnded(result)} after ${Math.round(performance.now() - started)} ms. ` +
					`Its kubectl calls:\n${argv || "(none)\n"}Its output:\n${result.stdout}${result.stderr}\n` +
					`Programs still running:\n${stillRunning()}`,
			);
		}
		const after = asRecord(parseJson(readFileSync(statePath, "utf8")), "fake cluster state");
		const stored = isRecord(after.secret) ? after.secret : {};
		const secret = Object.fromEntries(
			Object.entries(stored).map(([key, value]) => [
				key,
				Buffer.from(String(value), "base64").toString(),
			]),
		);
		return {
			status: result.status,
			output: `${result.stdout}${result.stderr}`,
			stdout: result.stdout,
			secret,
			argv,
		};
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}

let generated: ReturnType<typeof run> | undefined;

/** The result of a first run, for the cases that need a complete Secret and do not change it. */
function firstRun() {
	generated ??= run();
	assert.equal(generated.status, 0, generated.output);
	return generated;
}

const encoded = (secret: Record<string, string>) =>
	Object.fromEntries(
		Object.entries(secret).map(([key, value]) => [key, Buffer.from(value).toString("base64")]),
	);

await test(
	"a first run creates every generated key, each with its own value, and prints no value",
	{ skip },
	() => {
		const result = run({ env: { GITHUB_OAUTH_CLIENT_SECRET: "client-secret-value" } });
		assert.equal(result.status, 0, result.output);
		assert.deepEqual(
			Object.keys(result.secret).toSorted(byName),
			[...GENERATED, ...Object.keys(STORAGE), "GITHUB_OAUTH_CLIENT_SECRET"].toSorted(byName),
		);
		const values = GENERATED.filter((key) => key !== "DATABASE_ADMIN_USERNAME").map(
			(key) => result.secret[key],
		);
		assert.equal(new Set(values).size, values.length, "no two keys share a value");
		assert.match(result.secret.HEPHAESTUS_SECURITY_ENCRYPTION_KEY ?? "", /^[0-9a-f]{32}$/u);
		assert.match(result.secret.GITHUB_WEBHOOK_SECRET ?? "", /^[0-9a-f]{64}$/u);
		assert.equal(result.secret.DATABASE_ADMIN_USERNAME, "postgres");
		for (const stored of Object.values(result.secret).filter((value) => value !== "postgres")) {
			assert.ok(!result.output.includes(stored), "the output holds no value");
			assert.ok(!result.argv.includes(stored), "no kubectl argument holds a value");
		}
		assert.match(result.stdout, /^Added HEPHAESTUS_SECURITY_ENCRYPTION_KEY$/mu);
	},
);

await test("a second run keeps every key and changes nothing", { skip }, () => {
	const first = firstRun();
	const second = run({ cluster: { secret: encoded(first.secret) } });
	assert.equal(second.status, 0, second.output);
	assert.deepEqual(second.secret, first.secret);
	assert.match(second.stdout, /has every key: nothing changed/u);
	assert.ok(!second.argv.includes("patch"));
});

await test("a missing key is added, and the existing keys keep their values", { skip }, () => {
	const first = firstRun();
	const { HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY: _routing, ...partial } = first.secret;
	const result = run({ cluster: { secret: encoded(partial), volume: true } });
	assert.equal(result.status, 0, result.output);
	assert.equal(result.stdout.trim(), "Added HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY");
	for (const [key, kept] of Object.entries(partial)) {
		assert.equal(result.secret[key], kept);
	}
	assert.match(result.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY ?? "", /^[0-9a-f]{64}$/u);
});

await test(
	"a database volume without its Secret or an encryption key stops the run and changes nothing",
	{ skip },
	() => {
		const first = firstRun();
		for (const lost of [
			"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
			"DATABASE_ADMIN_USERNAME",
			"DATABASE_ADMIN_PASSWORD",
			undefined,
		]) {
			const { [lost ?? ""]: _lost, ...partial } = first.secret;
			const cluster =
				lost === undefined ? { volume: true } : { secret: encoded(partial), volume: true };
			const result = run({ cluster });
			assert.notEqual(result.status, 0, lost);
			assert.match(result.output, /Restore the Secret from your backup/u, lost);
			assert.deepEqual(result.secret, lost === undefined ? {} : partial, lost);
		}
	},
);

await test(
	"a failed API call or a failed generator stops the run and writes no key",
	{ skip },
	() => {
		const unreachable = run({ env: { FAKE_FAIL: "1" } });
		assert.notEqual(unreachable.status, 0);
		assert.deepEqual(unreachable.secret, {});

		for (const openssl of ["#!/bin/sh\nexit 1\n", "#!/bin/sh\necho 3f9a\nexit 1\n"]) {
			const broken = run({ tools: { openssl } });
			assert.notEqual(broken.status, 0);
			assert.deepEqual(broken.secret, {}, "no key with an empty or cut value");
		}
	},
);

await test(
	"a changed OAuth seed points to login-provider rotation without exposing the secret",
	{ skip },
	() => {
		const first = run({ env: { GITHUB_OAUTH_CLIENT_SECRET: "old-client-secret" } });
		const result = run({
			cluster: { secret: encoded(first.secret) },
			env: { GITHUB_OAUTH_CLIENT_SECRET: "new-client-secret" },
		});
		assert.equal(result.status, 0, result.output);
		assert.equal(result.stdout.trim(), "Changed GITHUB_OAUTH_CLIENT_SECRET");
		assert.equal(result.secret.GITHUB_OAUTH_CLIENT_SECRET, "new-client-secret");
		assert.match(
			result.output,
			/A login provider that already exists keeps its database credential/u,
		);
		assert.match(result.output, /Instance administration \/ Login providers/u);
		assert.match(result.output, /secret-custody#login-provider-secrets/u);
		assert.ok(!result.output.includes("client-secret"));
	},
);

await test(
	"an existing Secret without an OAuth key receives the missing startup credential",
	{ skip },
	() => {
		const first = firstRun();
		assert.equal(first.secret.GITHUB_OAUTH_CLIENT_SECRET, undefined);
		const result = run({
			cluster: { secret: encoded(first.secret) },
			env: { GITHUB_OAUTH_CLIENT_SECRET: "new-client-secret" },
		});
		assert.equal(result.status, 0, result.output);
		assert.equal(result.secret.GITHUB_OAUTH_CLIENT_SECRET, "new-client-secret");
		// The installer already uses this signal to restart the server and seed a missing provider.
		assert.equal(result.stdout.trim(), "Changed GITHUB_OAUTH_CLIENT_SECRET");
		assert.match(result.output, /for an existing provider/u);
		assert.ok(!result.output.includes("new-client-secret"));
	},
);

await test(
	"a value with quotes, '=', '#', '$' or spaces is stored exactly, on create and on patch",
	{ skip },
	() => {
		const odd = `a"b'c=d #e $f \\g h`;
		const created = run({ env: { GITHUB_OAUTH_CLIENT_SECRET: odd } });
		assert.equal(created.status, 0, created.output);
		assert.equal(created.secret.GITHUB_OAUTH_CLIENT_SECRET, odd);
		const { GITHUB_OAUTH_CLIENT_SECRET: _old, ...rest } = created.secret;
		const patched = run({
			cluster: { secret: encoded(rest) },
			env: { GITHUB_OAUTH_CLIENT_SECRET: odd },
		});
		assert.equal(patched.status, 0, patched.output);
		assert.equal(patched.secret.GITHUB_OAUTH_CLIENT_SECRET, odd);
	},
);

await test(
	"--backups adds the repository passphrase and the metadata writer password",
	{ skip },
	() => {
		const first = firstRun();
		const result = run({ cluster: { secret: encoded(first.secret) }, args: ["--backups"] });
		assert.equal(result.status, 0, result.output);
		assert.equal(
			result.stdout.trim(),
			"Added BACKUP_CIPHER_PASS\nAdded DATABASE_BACKUP_REPORTER_PASSWORD",
		);
		assert.match(result.secret.DATABASE_BACKUP_REPORTER_PASSWORD ?? "", /^[a-f0-9]{48}$/u);
		assert.match(result.secret.BACKUP_CIPHER_PASS ?? "", /^[A-Za-z0-9+/=]{64}$/u);
	},
);

await test("--metrics adds the monitor password only", { skip }, () => {
	const first = firstRun();
	const result = run({ cluster: { secret: encoded(first.secret) }, args: ["--metrics"] });
	assert.equal(result.status, 0, result.output);
	assert.equal(result.stdout.trim(), "Added DATABASE_MONITOR_PASSWORD");
	assert.match(result.secret.DATABASE_MONITOR_PASSWORD ?? "", /^[0-9a-f]{48}$/u);
});

await test(
	"an external database gives its own login, and new encryption keys need --new-keys",
	{ skip },
	() => {
		const login = {
			DATABASE_OWNER_PASSWORD: "owner-password",
			DATABASE_APP_PASSWORD: "database-password",
		};
		const withoutLogin = run({ args: ["--external-database", "--new-keys"] });
		assert.notEqual(withoutLogin.status, 0);
		assert.match(withoutLogin.output, /set DATABASE_OWNER_PASSWORD/u);
		assert.deepEqual(withoutLogin.secret, {});

		const withoutChoice = run({ args: ["--external-database"], env: login });
		assert.notEqual(withoutChoice.status, 0);
		assert.match(withoutChoice.output, /restore both keys from your backup/u);
		assert.deepEqual(withoutChoice.secret, {});

		const result = run({
			args: ["--external-database", "--new-keys"],
			env: login,
		});
		assert.equal(result.status, 0, result.output);
		assert.equal(result.secret.DATABASE_OWNER_PASSWORD, "owner-password");
		assert.equal(result.secret.DATABASE_APP_PASSWORD, "database-password");
		assert.equal(
			result.secret.DATABASE_ADMIN_PASSWORD,
			undefined,
			"the chart never holds its administrator",
		);
		assert.match(result.secret.HEPHAESTUS_SECURITY_ENCRYPTION_KEY ?? "", /^[0-9a-f]{32}$/u);
		assert.ok(!result.output.includes("password"));

		// No login contains a CR.
		const carriage = run({
			args: ["--external-database", "--new-keys"],
			env: { ...login, DATABASE_APP_PASSWORD: "database\rpassword" },
		});
		assert.notEqual(carriage.status, 0);
		assert.match(carriage.output, /the value of DATABASE_APP_PASSWORD holds a line break/u);
		assert.deepEqual(carriage.secret, {});
	},
);

await test("the installer keeps the Secret only through the script", () => {
	const installer = readFileSync(
		fileURLToPath(new URL("../deploy/platform/k3s-install.sh", import.meta.url)),
		"utf8",
	);
	assert.match(
		installer,
		/sh "\$HERE\/hephaestus-keys\.sh" --namespace "\$NAMESPACE" --secret "\$SECRET"/u,
	);
	assert.doesNotMatch(installer, /has \w+ \|\| add /u, "the installer generates no key itself");
	assert.match(
		installer,
		/for file in hephaestus-keys\.sh /u,
		"the installer requires the script beside it",
	);
});

/** A fresh folder for a key file, removed after the test. */
function keyFolder(): { file: (name: string) => string; done: () => void } {
	const folder = mkdtempSync(path.join(tmpdir(), "heph-keys-file-"));
	return {
		file: (name) => path.join(folder, name),
		done: () => rmSync(folder, { recursive: true, force: true }),
	};
}

await test(
	"--export-keys writes exactly the keys a restore needs, readable only by the owner",
	{ skip },
	() => {
		const first = run({ args: ["--backups"] });
		const folder = keyFolder();
		try {
			const file = folder.file("keys.env");
			const result = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--export-keys", file],
			});
			assert.equal(result.status, 0, result.output);
			assert.equal((statSync(file).mode % 0o1000).toString(8), "600");
			const written = Object.fromEntries(
				readFileSync(file, "utf8")
					.split("\n")
					.filter(Boolean)
					.map((line) => [line.slice(0, line.indexOf("=")), line.slice(line.indexOf("=") + 1)]),
			);
			assert.deepEqual(Object.keys(written).toSorted(byName), [
				"BACKUP_CIPHER_PASS",
				"DATABASE_ADMIN_USERNAME",
				"HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY",
				"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
			]);
			for (const [key, value] of Object.entries(written)) {
				assert.equal(value, first.secret[key]);
			}
			for (const stored of Object.values(written).filter((value) => value !== "postgres")) {
				assert.ok(!result.output.includes(stored), "the output holds no value");
			}
			assert.deepEqual(result.secret, first.secret, "an export changes nothing");

			const again = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--export-keys", file],
			});
			assert.notEqual(again.status, 0, "an existing file is never overwritten");
			assert.match(again.output, /name a new file/u);
		} finally {
			folder.done();
		}
	},
);

await test(
	"--export-keys refuses a Secret without its encryption keys or with an empty key, and a mixed run",
	{ skip },
	() => {
		const folder = keyFolder();
		try {
			const first = firstRun();
			const { HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY: _lost, ...partial } = first.secret;
			const lacking = run({
				cluster: { secret: encoded(partial) },
				args: ["--export-keys", folder.file("a.env")],
			});
			assert.notEqual(lacking.status, 0);
			assert.match(lacking.output, /lacks an encryption key/u);
			assert.ok(!existsSync(folder.file("a.env")));

			for (const key of ["HEPHAESTUS_SECURITY_ENCRYPTION_KEY", "DATABASE_ADMIN_USERNAME"]) {
				const empty = run({
					cluster: { secret: encoded({ ...first.secret, [key]: "" }) },
					args: ["--export-keys", folder.file("c.env")],
				});
				assert.notEqual(empty.status, 0);
				assert.match(empty.output, new RegExp(`holds an empty ${key}:`, "u"));
				assert.ok(!existsSync(folder.file("c.env")), "nothing is exported");
			}

			const mixed = run({ args: ["--backups", "--export-keys", folder.file("b.env")] });
			assert.notEqual(mixed.status, 0);
			assert.match(mixed.output, /run alone/u);
		} finally {
			folder.done();
		}
	},
);

await test(
	"--check-keys reports each key as matching or not, and fails on any difference",
	{ skip },
	() => {
		const first = firstRun();
		const folder = keyFolder();
		try {
			const file = folder.file("keys.env");
			assert.equal(
				run({ cluster: { secret: encoded(first.secret) }, args: ["--export-keys", file] }).status,
				0,
			);

			const same = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--check-keys", file],
			});
			assert.equal(same.status, 0, same.output);
			assert.match(same.stdout, /^HEPHAESTUS_SECURITY_ENCRYPTION_KEY: matches$/mu);

			const rotated = {
				...first.secret,
				HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY: "f".repeat(32),
			};
			const differs = run({ cluster: { secret: encoded(rotated) }, args: ["--check-keys", file] });
			assert.notEqual(differs.status, 0);
			assert.match(
				differs.stdout,
				/^HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY: differs from the Secret$/mu,
			);
			assert.ok(!differs.output.includes("f".repeat(32)), "the output holds no value");

			// A line break at the end of a Secret value is a difference, though $(...) would drop it.
			const trailing = {
				...first.secret,
				HEPHAESTUS_SECURITY_ENCRYPTION_KEY: `${first.secret.HEPHAESTUS_SECURITY_ENCRYPTION_KEY ?? ""}\n`,
			};
			const broken = run({ cluster: { secret: encoded(trailing) }, args: ["--check-keys", file] });
			assert.notEqual(broken.status, 0);
			assert.match(
				broken.stdout,
				/^HEPHAESTUS_SECURITY_ENCRYPTION_KEY: differs from the Secret$/mu,
			);

			const added = { ...first.secret, BACKUP_CIPHER_PASS: "passphrase" };
			const missing = run({ cluster: { secret: encoded(added) }, args: ["--check-keys", file] });
			assert.notEqual(missing.status, 0);
			assert.match(missing.stdout, /^BACKUP_CIPHER_PASS: not in the file$/mu);
		} finally {
			folder.done();
		}
	},
);

await test("an empty file name is refused, so a backup run never creates keys", { skip }, () => {
	for (const flag of ["--export-keys", "--check-keys"]) {
		const result = run({ args: [flag, ""] });
		assert.notEqual(result.status, 0);
		assert.match(result.output, /needs a file/u);
		assert.deepEqual(result.secret, {}, "no Secret was created");
	}
});

await test(
	"--export-keys refuses a key whose value holds a line break, and prints no part of it",
	{ skip },
	() => {
		const first = firstRun();
		const broken = {
			...first.secret,
			HEPHAESTUS_SECURITY_ENCRYPTION_KEY: "first-half\nsecond-half",
		};
		const folder = keyFolder();
		try {
			const result = run({
				cluster: { secret: encoded(broken) },
				args: ["--export-keys", folder.file("keys.env")],
			});
			assert.notEqual(result.status, 0);
			assert.match(result.output, /line break/u);
			assert.ok(!result.output.includes("half"));
			assert.ok(!existsSync(folder.file("keys.env")));
		} finally {
			folder.done();
		}
	},
);

await test(
	"--check-keys reads a file with CRLF lines, and refuses a malformed or empty file",
	{ skip },
	() => {
		const first = firstRun();
		const folder = keyFolder();
		try {
			const exported = folder.file("keys.env");
			assert.equal(
				run({ cluster: { secret: encoded(first.secret) }, args: ["--export-keys", exported] })
					.status,
				0,
			);
			const crlf = folder.file("crlf.env");
			writeFileSync(crlf, readFileSync(exported, "utf8").replaceAll("\n", "\r\n"));
			const windows = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--check-keys", crlf],
			});
			assert.equal(windows.status, 0, windows.output);

			const malformed = folder.file("malformed.env");
			writeFileSync(malformed, "HEPHAESTUS_SECURITY_ENCRYPTION_KEY\n");
			const bad = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--check-keys", malformed],
			});
			assert.notEqual(bad.status, 0);
			assert.match(bad.output, /not KEY=VALUE/u);

			const empty = folder.file("empty.env");
			writeFileSync(empty, "# no keys\n");
			const none = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--check-keys", empty],
			});
			assert.notEqual(none.status, 0);
			assert.match(none.output, /holds no key/u);
		} finally {
			folder.done();
		}
	},
);

/** A stand-in for a tool that ends each output line with CRLF, as tools on Windows do. */
function windowsTool(tool: string): string {
	return `#!/bin/sh\n"${realTool(tool)}" "$@" | awk '{ printf "%s\\r\\n", $0 }'\n`;
}

await test(
	"a jq and an openssl that end their lines with CRLF, as on Windows, change no result",
	{ skip },
	() => {
		const windowsJq = windowsTool("jq");
		const first = run({ args: ["--backups"], tools: { openssl: windowsTool("openssl") } });
		assert.equal(first.status, 0, first.output);
		for (const [key, value] of Object.entries(first.secret)) {
			assert.ok(!/[\r\n]/u.test(value), `${key} holds no line break`);
		}
		const second = run({ cluster: { secret: encoded(first.secret) }, tools: { jq: windowsJq } });
		assert.equal(second.status, 0, second.output);
		assert.deepEqual(second.secret, first.secret, "a repeat run keeps every key");
		const folder = keyFolder();
		try {
			const file = folder.file("keys.env");
			const exported = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--export-keys", file],
				tools: { jq: windowsJq },
			});
			assert.equal(exported.status, 0, exported.output);
			assert.ok(!readFileSync(file, "utf8").includes("\r"));
			const checked = run({
				cluster: { secret: encoded(first.secret) },
				args: ["--check-keys", file],
				tools: { jq: windowsJq },
			});
			assert.equal(checked.status, 0, checked.output);
			assert.doesNotMatch(checked.output, /differs|not in/u);
		} finally {
			folder.done();
		}
	},
);

/** A Secret without its signing keys, to prove that a routing rotation changed nothing else. */
const withoutSigningKeys = (secret: Record<string, string>) =>
	Object.fromEntries(
		Object.entries(secret).filter(
			([key]) => !key.startsWith("HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY"),
		),
	);

const restarts = (argv: string) =>
	argv
		.split("\n")
		.filter((line) => line.includes('"rollout"') && line.includes('"restart"'))
		.map((line) => /deployment\.apps\/hephaestus-(?<role>[\w-]+)/u.exec(line)?.groups?.role ?? "");

/** Each rollout command in order, as "restart server" or "status server". */
const rollouts = (argv: string) =>
	argv
		.split("\n")
		.map(
			(line) =>
				/"rollout","(?<verb>\w+)","deployment\.apps\/hephaestus-(?<role>[\w-]+)"/u.exec(line)
					?.groups,
		)
		.filter((groups) => groups !== undefined)
		.map((groups) => `${groups.verb ?? ""} ${groups.role ?? ""}`);

await test(
	"--rotate replaces the state-cookie key alone, and restarts the server",
	{ skip },
	() => {
		const first = firstRun();
		const result = run({
			cluster: { secret: encoded(first.secret) },
			args: ["--rotate", "HEPHAESTUS_AUTH_STATE_COOKIE_KEY"],
			tools: { openssl: windowsTool("openssl") },
		});
		assert.equal(result.status, 0, result.output);
		assert.match(result.secret.HEPHAESTUS_AUTH_STATE_COOKIE_KEY ?? "", /^[A-Za-z0-9+/]{43}=$/u);
		assert.notEqual(
			result.secret.HEPHAESTUS_AUTH_STATE_COOKIE_KEY,
			first.secret.HEPHAESTUS_AUTH_STATE_COOKIE_KEY,
		);
		const { HEPHAESTUS_AUTH_STATE_COOKIE_KEY: _new, ...rest } = result.secret;
		const { HEPHAESTUS_AUTH_STATE_COOKIE_KEY: _old, ...before } = first.secret;
		assert.deepEqual(rest, before, "no other key changed");
		assert.deepEqual(restarts(result.argv), ["server"]);
		assert.ok(!result.output.includes(result.secret.HEPHAESTUS_AUTH_STATE_COOKIE_KEY ?? "-"));
	},
);

await test(
	"--rotate keeps the webhook signing key as the previous one, and restarts the server that reads it",
	{ skip },
	() => {
		const first = firstRun();
		const result = run({
			cluster: { secret: encoded(first.secret) },
			args: ["--rotate", "HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY"],
		});
		assert.equal(result.status, 0, result.output);
		assert.equal(
			result.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY_PREVIOUS,
			first.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY,
		);
		assert.match(result.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY ?? "", /^[0-9a-f]{64}$/u);
		assert.notEqual(
			result.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY,
			first.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY,
		);
		assert.deepEqual(
			rollouts(result.argv),
			["restart server", "status server"],
			"the server restarts and is ready again",
		);
		assert.deepEqual(
			withoutSigningKeys(result.secret),
			withoutSigningKeys(first.secret),
			"no other key changed",
		);
		for (const value of [
			result.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY,
			first.secret.HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY,
		]) {
			assert.ok(!result.output.includes(value ?? "-"), "the output holds no value");
			assert.ok(!result.argv.includes(value ?? "-"), "no kubectl argument holds a value");
		}

		// A second rotation would drop the previous value, so it is refused and changes nothing.
		const again = run({
			cluster: { secret: encoded(result.secret) },
			args: ["--rotate", "HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY"],
		});
		assert.notEqual(again.status, 0);
		assert.match(again.output, /retire it first/u);
		assert.deepEqual(again.secret, result.secret);
		assert.deepEqual(restarts(again.argv), []);

		// A server that never becomes ready fails the run, and the run says so.
		const stuck = run({
			cluster: { secret: encoded(first.secret), unready: ["server"] },
			args: ["--rotate", "HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY"],
		});
		assert.notEqual(stuck.status, 0);
		assert.deepEqual(restarts(stuck.argv), ["server"]);
		assert.match(stuck.output, /hephaestus-server restarted, but it is not ready/u);
	},
);

await test(
	"--rotate keeps the GitHub webhook secret as the previous one until it is retired",
	{ skip },
	() => {
		const first = firstRun();
		const result = run({
			cluster: { secret: encoded(first.secret) },
			args: ["--rotate", "GITHUB_WEBHOOK_SECRET"],
		});
		assert.equal(result.status, 0, result.output);
		const {
			GITHUB_WEBHOOK_SECRET: current,
			GITHUB_WEBHOOK_SECRET_PREVIOUS: previous,
			GITHUB_WEBHOOK_SECRET_PREVIOUS_UNTIL: until,
			...others
		} = result.secret;
		const { GITHUB_WEBHOOK_SECRET: before, ...unchanged } = first.secret;
		assert.equal(previous, before);
		assert.match(until ?? "", /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$/u);
		const days = (Date.parse(until ?? "") - Date.now()) / 86_400_000;
		assert.ok(days > 6.9 && days <= 7, "the previous secret ends after seven days");
		assert.match(current ?? "", /^[0-9a-f]{64}$/u);
		assert.notEqual(current, before);
		assert.deepEqual(others, unchanged, "no other key changed");
		assert.deepEqual(rollouts(result.argv), ["restart server", "status server"]);
		assert.match(result.output, /set the new GITHUB_WEBHOOK_SECRET at GitHub/u);
		for (const value of [current, before]) {
			assert.ok(!result.output.includes(value ?? "-"), "the output holds no value");
			assert.ok(!result.argv.includes(value ?? "-"), "no kubectl argument holds a value");
		}

		const again = run({
			cluster: { secret: encoded(result.secret) },
			args: ["--rotate", "GITHUB_WEBHOOK_SECRET"],
		});
		assert.notEqual(again.status, 0);
		assert.match(again.output, /Retire the previous webhook secret/u);
		assert.deepEqual(again.secret, result.secret);
		assert.deepEqual(restarts(again.argv), []);
	},
);

await test("--rotate refuses every other key, a missing Secret, and a mixed run", { skip }, () => {
	const first = firstRun();
	for (const key of [
		"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
		"DATABASE_APP_PASSWORD",
		"HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY",
	]) {
		const refused = run({ cluster: { secret: encoded(first.secret) }, args: ["--rotate", key] });
		assert.notEqual(refused.status, 0);
		assert.match(refused.output, /Rotate a value section of Secret custody/u);
		assert.deepEqual(refused.secret, first.secret);
	}
	const missing = run({ args: ["--rotate", "HEPHAESTUS_AUTH_STATE_COOKIE_KEY"] });
	assert.notEqual(missing.status, 0);
	assert.deepEqual(missing.secret, {});
	const mixed = run({ args: ["--rotate", "HEPHAESTUS_AUTH_STATE_COOKIE_KEY", "--backups"] });
	assert.notEqual(mixed.status, 0);
	assert.match(mixed.output, /each run alone/u);
});

await test("--rotate changes nothing unless each role has exactly one Deployment", { skip }, () => {
	const first = firstRun();
	for (const deployments of [{ server: [] }, { server: ["one", "two"] }]) {
		const result = run({
			cluster: { secret: encoded(first.secret), deployments },
			args: ["--rotate", "HEPHAESTUS_AUTH_STATE_COOKIE_KEY"],
		});
		assert.notEqual(result.status, 0);
		assert.match(result.output, /exactly one server Deployment/u);
		assert.deepEqual(result.secret, first.secret);
		assert.deepEqual(restarts(result.argv), []);
	}
});

/** The keys of the Secret with a new name, as the script lists them. */
const RENAMED = new Map(
	(/RENAMED_KEYS='(?<pairs>[^']*)'/u.exec(readFileSync(SCRIPT, "utf8"))?.groups?.pairs ?? "")
		.split("\n")
		.map((line): [string, string] => {
			const [old = "", current = ""] = line.split("=");
			return [old, current];
		}),
);
const PEM = "-----BEGIN PRIVATE KEY-----\nold-app-key-line\n-----END PRIVATE KEY-----\n";
/** A Secret of the release before the new names, with a value that names its key. */
const oldSecret = () => ({
	...STORAGE,
	HEPHAESTUS_RUNTIME_TOKEN: "a".repeat(64),
	...Object.fromEntries([...RENAMED.keys()].map((key) => [key, `value-of-${key.toLowerCase()}`])),
	GH_APP_PRIVATE_KEY: PEM,
	DATABASE_ADMIN_USERNAME: "postgres",
	DATABASE_ADMIN_PASSWORD: "admin",
	DATABASE_OWNER_PASSWORD: "owner",
	DATABASE_APP_PASSWORD: "app",
	HEPHAESTUS_SECURITY_ENCRYPTION_KEY: "encryption",
	HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY: "credential",
	HEPHAESTUS_AUTH_STATE_COOKIE_KEY: "cookie",
	GITHUB_OAUTH_CLIENT_SECRET: "client",
});
const underBothNames = () => {
	const old: Record<string, string> = oldSecret();
	return {
		...old,
		...Object.fromEntries([...RENAMED].map(([key, current]) => [current, old[key] ?? ""])),
	};
};
const showsNoValue = (result: ReturnType<typeof run>, secret: Record<string, string>) => {
	for (const value of Object.values(secret)) {
		// A short value such as "app" is also part of a name.
		if (value.length <= 12) {
			continue;
		}
		assert.ok(!result.output.includes(value), "the output holds no value");
		assert.ok(!result.argv.includes(value), "no kubectl argument holds a value");
	}
};

await test("the script, the chart and the server agree on the keys with a new name", () => {
	const root = new URL("../", import.meta.url);
	const read = (file: string) => readFileSync(new URL(file, root), "utf8");
	const block =
		/define "hephaestus\.renamedKeys" -\}\}\n(?<list>[\s\S]*?)\{\{- end/u.exec(
			read("deploy/chart/hephaestus/templates/_helpers.tpl"),
		)?.groups?.list ?? "";
	const chart = block
		.trim()
		.split("\n")
		.map((line) => line.split(": "));
	assert.deepEqual(chart, [...RENAMED]);
	const server = read(
		"server/application/src/main/resources/META-INF/renamed-settings.properties",
	).split("\n");
	assert.equal(RENAMED.size, 13);
	for (const [old, current] of RENAMED) {
		assert.ok(server.includes(`${old}=${current}`), `the server names ${old}`);
	}
});

for (const args of [[], ["--rename-keys"]]) {
	const name = args.length === 0 ? "a run without a mode" : "--rename-keys";
	await test(`${name} gives an old Secret the new names, also after a restore`, { skip }, () => {
		const secret = oldSecret();
		const first = run({ cluster: { secret: encoded(secret), volume: true }, args });
		assert.equal(first.status, 0, first.output);
		assert.deepEqual(first.secret, underBothNames());
		assert.equal(first.secret.GITHUB_APP_PRIVATE_KEY, PEM);
		assert.match(first.stdout, /^Copied WEBHOOK_SECRET to GITHUB_WEBHOOK_SECRET$/mu);
		assert.doesNotMatch(first.stdout, /^Added/mu);
		showsNoValue(first, secret);

		const second = run({ cluster: { secret: encoded(first.secret), volume: true }, args });
		assert.equal(second.status, 0, second.output);
		assert.match(second.stdout, /nothing changed/u);
		assert.deepEqual(second.secret, first.secret);
	});

	await test(`${name} finishes a rename that stopped halfway`, { skip }, () => {
		const { SLACK_SIGNING_SECRET, GITHUB_APP_PRIVATE_KEY, ...halfway } = Object.fromEntries(
			Object.entries(underBothNames()),
		);
		assert.ok(SLACK_SIGNING_SECRET !== undefined && GITHUB_APP_PRIVATE_KEY !== undefined);
		const result = run({ cluster: { secret: encoded(halfway), volume: true }, args });
		assert.equal(result.status, 0, result.output);
		assert.deepEqual(result.secret, underBothNames());
		assert.equal(result.stdout.match(/^Copied /gmu)?.length, 2);
	});

	await test(`${name} refuses two different values and shows neither`, { skip }, () => {
		const secret = { ...oldSecret(), GITHUB_WEBHOOK_SECRET: "another-webhook-secret" };
		const result = run({ cluster: { secret: encoded(secret), volume: true }, args });
		assert.equal(result.status, 1);
		assert.match(result.output, /WEBHOOK_SECRET \(old\) and GITHUB_WEBHOOK_SECRET \(new\)/u);
		assert.deepEqual(result.secret, secret);
		showsNoValue(result, secret);
	});
}

await test("--rename-keys adds nothing else, and an empty old key stays empty", { skip }, () => {
	const secret = { WEBHOOK_SECRET: "the-webhook-secret", GH_AUTH_TOKEN: "" };
	const result = run({ cluster: { secret: encoded(secret) }, args: ["--rename-keys"] });
	assert.equal(result.status, 0, result.output);
	assert.deepEqual(result.secret, {
		...secret,
		GITHUB_WEBHOOK_SECRET: "the-webhook-secret",
		GITHUB_CONTRIBUTORS_TOKEN: "",
	});
	const empty = run({
		cluster: { secret: encoded({ ...oldSecret(), WEBHOOK_SECRET: "" }), volume: true },
	});
	assert.equal(empty.status, 0, empty.output);
	assert.equal(empty.secret.GITHUB_WEBHOOK_SECRET, "", "no random value that GitHub does not have");
	assert.equal(run({ args: ["--rename-keys"] }).status, 1, "a missing Secret is no success");
});

await test("a Secret that changed during the run gets no copies", { skip }, () => {
	const secret = oldSecret();
	const result = run({
		cluster: { secret: encoded(secret), volume: true, resourceVersion: "8" },
		args: ["--rename-keys"],
	});
	assert.notEqual(result.status, 0);
	assert.deepEqual(result.secret, secret);
	assert.doesNotMatch(result.stdout, /Copied/u);
});

await test("--remove-old-keys removes the old keys when the new release runs", { skip }, () => {
	const result = run({
		cluster: { secret: encoded(underBothNames()) },
		args: ["--remove-old-keys"],
	});
	assert.equal(result.status, 0, result.output);
	const kept = Object.entries(underBothNames()).filter(([key]) => !RENAMED.has(key));
	assert.deepEqual(result.secret, Object.fromEntries(kept));
	assert.match(result.stdout, /^Removed WEBHOOK_SECRET, which is now GITHUB_WEBHOOK_SECRET$/mu);
	const again = run({ cluster: { secret: encoded(result.secret) }, args: ["--remove-old-keys"] });
	assert.equal(again.status, 0, again.output);
	assert.match(again.stdout, /nothing changed/u);
});

await test(
	"--remove-old-keys keeps what the previous release or the operator needs",
	{ skip },
	() => {
		const both: Record<string, string> = underBothNames();
		const refusals: [string, Cluster, RegExp][] = [
			[
				"a server of the previous release",
				{ serverReads: ["WEBHOOK_SECRET"] },
				/upgrade the release/u,
			],
			["a rollout that is not finished", { unready: ["server"] }, /is not ready/u],
			["no server", { deployments: { server: [] } }, /exactly one server Deployment/u],
			["two servers", { deployments: { server: ["a", "b"] } }, /exactly one server Deployment/u],
			["a stopped server", { replicas: 0 }, /the server is stopped/u],
			["a key without a copy", { secret: encoded(oldSecret()) }, /Run --rename-keys first/u],
			[
				"two different values",
				{ secret: encoded({ ...both, SLACK_CLIENT_SECRET: "another-client-secret" }) },
				/different values/u,
			],
		];
		for (const [name, cluster, message] of refusals) {
			const before = cluster.secret ?? encoded(both);
			const result = run({ cluster: { secret: before, ...cluster }, args: ["--remove-old-keys"] });
			assert.equal(result.status, 1, name);
			assert.match(result.output, message, name);
			assert.deepEqual(encoded(result.secret), before, name);
		}
	},
);

await test("--rotate waits until the old keys are gone", { skip }, () => {
	for (const key of ["GITHUB_WEBHOOK_SECRET", "HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY"]) {
		const both: Record<string, string> = underBothNames();
		const result = run({ cluster: { secret: encoded(both) }, args: ["--rotate", key] });
		assert.equal(result.status, 1, key);
		assert.match(result.output, /run --remove-old-keys/u, key);
		assert.deepEqual(result.secret, both, key);
	}
});

await test("missing runtime storage settings leave the release Secret untouched", { skip }, () => {
	for (const key of [
		"HEPHAESTUS_RUNTIME_AWS_SECRET_ACCESS_KEY",
		"HEPHAESTUS_EVIDENCE_ACCESS_KEY",
	]) {
		const result = run({ env: { [key]: "" } });
		assert.notEqual(result.status, 0);
		assert.ok(result.output.includes(key));
		assert.deepEqual(result.secret, {});
	}
});
