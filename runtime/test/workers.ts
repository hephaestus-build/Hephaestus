import assert from "node:assert/strict";
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { on, once } from "node:events";
import {
	existsSync,
	globSync,
	mkdtempSync,
	readdirSync,
	readFileSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";
import { env as own } from "node:process";
import { createInterface, type Interface } from "node:readline";
import { setTimeout as delay } from "node:timers/promises";
import { gunzipSync } from "node:zlib";
import { z } from "zod";

import { plantedKey } from "./provider.ts";

const cwd = path.resolve(import.meta.dirname, "..");
const binary =
	process.env.WORKERD ??
	z.object({ default: z.string() }).parse(createRequire(import.meta.url)("workerd")).default;
const port = z.int().min(1).max(65_535);
const listen = z.object({ event: z.literal("listen"), socket: z.literal("h"), port });

/** In a cluster, workerd first announces the socket for its peers as another event. */
async function listening(lines: Interface) {
	for await (const [line] of on(lines, "line", { signal: AbortSignal.timeout(15_000) })) {
		const socket = listen.safeParse(JSON.parse(z.string().parse(line)));
		if (socket.success) {
			return [socket.data.port];
		}
	}
	throw new Error("No review socket");
}

/** With this bucket, an engine keeps its durable state there and starts on an empty disk. */
export const bucket = own.WORKERD_CLUSTER_BUCKET;
const setting = (name: string) => own[name] ?? "";
const storage = "--directory-path=do-storage=";

/** Reads one path of the store, or nothing when the engine has just deleted it. curl signs the request. */
function fetched(from: string) {
	const { status, stdout } = spawnSync(
		"curl",
		["-s", "--fail", "--config", "-", `${setting("AWS_ENDPOINT_URL_S3")}/${from}`],
		{
			input: `aws-sigv4 = "aws:amz:${setting("AWS_REGION")}:s3"\nuser = "${setting("AWS_ACCESS_KEY_ID")}:${setting("AWS_SECRET_ACCESS_KEY")}"\n`,
			maxBuffer: 2 ** 28,
		},
	);
	assert.ok(status === 0 || status === 22, `curl exit ${String(status)}`);
	return status === 0 ? stdout : undefined;
}

/**
 * An engine that replaces a lost one refuses a durable object until the lease of the lost one ends.
 * Java sends the request again.
 */
export async function answered(send: () => Promise<Response>) {
	for (let left = bucket === undefined ? 0 : 60; ; left -= 1) {
		const response = await send();
		if (response.status !== 503 || left === 0) {
			return response;
		}
		await response.body?.cancel();
		await delay(1000);
	}
}

export class Workers extends AsyncDisposableStack {
	readonly #state = `${bucket ?? ""}/${randomUUID()}`;
	readonly #key = randomBytes(32).toString("hex");

	/** Only the bucket can carry state past a crash when each engine gets an empty disk. */
	private cluster(name: string, options: string[], env: NodeJS.ProcessEnv) {
		if (bucket === undefined || !options.some((option) => option.startsWith(storage))) {
			return { config: `dist/${name}.capnp`, options, env };
		}
		// A lost engine keeps its objects for 20 seconds. Tests lose many.
		const config = `dist/${name}-${randomUUID()}.capnp`;
		const given = readFileSync(path.join(cwd, `dist/${name}.capnp`), "utf8");
		const start = "config :Workerd.Config = (";
		assert.ok(given.includes(start));
		writeFileSync(
			path.join(cwd, config),
			given.replace(start, `${start}cluster=(unsafeTimeDivisor=5),`),
		);
		this.defer(() => rmSync(path.join(cwd, config)));
		const fresh = options.map((option) => {
			if (!option.startsWith(storage)) {
				return option;
			}
			const disk = option.slice(storage.length);
			for (const old of readdirSync(disk)) {
				rmSync(path.join(disk, old), { recursive: true });
			}
			return storage + mkdtempSync(path.join(disk, "engine-"));
		});
		return {
			config,
			options: [...fresh, "--cluster-addr=127.0.0.1:0"],
			env: {
				...env,
				WORKERD_CLUSTER_BUCKET: this.#state,
				WORKERD_CLUSTER_KEY: this.#key,
				WORKERD_CLUSTER_STOP_TIMEOUT_MS: own.WORKERD_CLUSTER_STOP_TIMEOUT_MS,
				AWS_ENDPOINT_URL_S3: own.AWS_ENDPOINT_URL_S3,
				AWS_REGION: own.AWS_REGION,
				AWS_ACCESS_KEY_ID: own.AWS_ACCESS_KEY_ID,
				AWS_SECRET_ACCESS_KEY: own.AWS_SECRET_ACCESS_KEY,
			},
		};
	}

	/** The logs and snapshots of durable objects in the bucket that contain this text. */
	private holding(text: string) {
		const [name = "", ...prefix] = this.#state.replace("s3://", "").split("/");
		const listed = fetched(
			`${name}?list-type=2&prefix=${encodeURIComponent(`${prefix.join("/")}/v1/do/`)}`,
		)?.toString();
		assert.ok(listed !== undefined);
		assert.match(listed, /<IsTruncated>false</u);
		return [...listed.matchAll(/<Key>(?<key>[^<]+\/(?:log|snapshot)\/[^<]+)</gu)]
			.map((found) => found.groups?.key ?? "")
			.filter((key) => {
				const bytes = fetched(`${name}/${key.split("/").map(encodeURIComponent).join("/")}`);
				return bytes !== undefined && gunzipSync(bytes).includes(text);
			});
	}

	/** The files of the engine, and its objects in the bucket, that contain this text in either form of a string. */
	private storing(options: string[], text: string) {
		const disk = options.find((option) => option.startsWith(storage))?.slice(storage.length);
		const files =
			disk === undefined || !existsSync(disk)
				? []
				: globSync("**/*", { cwd: disk, withFileTypes: true })
						.filter((entry) => entry.isFile())
						.map((entry) => path.join(entry.parentPath, entry.name));
		const held = files.filter((file) => {
			const bytes = readFileSync(file);
			return bytes.includes(text) || bytes.includes(text, 0, "utf16le");
		});
		return [...held, ...(bucket === undefined ? [] : this.holding(text))];
	}

	/**
	 * Guards `forgets`: it proves nothing about a text that the bucket never held. A compaction can replace
	 * the files between the list and the read.
	 */
	async holds(texts: string[]) {
		for (const text of bucket === undefined ? [] : texts) {
			for (let left = 5; this.holding(text).length === 0; left -= 1) {
				assert.notEqual(left, 0, `The bucket does not hold ${text}`);
				await delay(1000);
			}
		}
	}

	/**
	 * The engine deletes old logs some seconds after an erasure, not with it. If it stopped before that, the
	 * alarm of the object starts it on the next engine.
	 */
	async forgets(texts: string[]) {
		const held = () =>
			bucket === undefined
				? []
				: texts.flatMap((text) => this.holding(text).map((key) => `${text}: ${key}`));
		for (let left = 60; held().length > 0 && left > 0; left -= 1) {
			await delay(1000);
		}
		assert.deepEqual(held(), []);
	}

	private async ready(worker: ChildProcess, event: Promise<unknown[]>) {
		const exit = once(worker, "exit");
		this.defer(async () => {
			if (worker.exitCode === null && worker.signalCode === null) {
				worker.kill();
				await exit;
			}
		});
		const first = await Promise.race([event, exit]);
		if (worker.exitCode !== null || worker.signalCode !== null) {
			throw new Error("Worker exited before listening");
		}
		return first;
	}

	async serve(
		name: string,
		given: string[] = [],
		shared: NodeJS.ProcessEnv = {},
		address = "127.0.0.1:0",
	) {
		const { config, options, env } = this.cluster(name, given, shared);
		const printed: string[] = [];
		// Registered first, so it runs after the engine stopped and wrote everything.
		this.defer(() => {
			assert.ok(!printed.join("").includes(plantedKey), "The engine printed the key of a provider");
			assert.deepEqual(
				this.storing(options, plantedKey),
				[],
				"A store holds the key of a provider",
			);
		});
		const worker = spawn(
			binary,
			[
				"serve",
				"--experimental",
				"-I",
				"dist",
				"--control-fd=1",
				`--socket-addr=h=${address}`,
				...options,
				config,
			],
			{ cwd, env, stdio: ["ignore", "pipe", "pipe"] },
		);
		for (const stream of [worker.stdout, worker.stderr]) {
			stream.on("data", (part: Buffer) => {
				printed.push(part.toString());
			});
		}
		worker.stderr.pipe(process.stderr, { end: false });
		const lines = createInterface({ input: worker.stdout });
		const [first] = await this.ready(worker, listening(lines));
		return { worker, port: port.parse(first) };
	}

	async supervise() {
		const worker = spawn(process.execPath, ["supervisor.ts"], {
			cwd,
			stdio: ["ignore", "inherit", "inherit", "ipc"],
			env: { PORT: "0", WORKERD: binary },
		});
		const [first] = await this.ready(
			worker,
			once(worker, "message", { signal: AbortSignal.timeout(15_000) }),
		);
		return { worker, port: port.parse(first) };
	}
}
