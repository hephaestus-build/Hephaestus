import { spawn, type ChildProcess } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { on, once } from "node:events";
import { mkdtempSync, readdirSync, rmSync } from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";
import { env as own } from "node:process";
import { createInterface, type Interface } from "node:readline";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";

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
const storage = "--directory-path=do-storage=";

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
	readonly #state = `${bucket}/${randomUUID()}`;
	readonly #key = randomBytes(32).toString("hex");

	/** Only the bucket can carry state past a crash when each engine gets an empty disk. */
	private cluster(options: string[], env: NodeJS.ProcessEnv) {
		if (bucket === undefined || !options.some((option) => option.startsWith(storage))) {
			return { options, env };
		}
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

	async serve(name: string, given: string[] = [], shared: NodeJS.ProcessEnv = {}) {
		const { options, env } = this.cluster(given, shared);
		const worker = spawn(
			binary,
			[
				"serve",
				"--experimental",
				"-I",
				"dist",
				"--control-fd=1",
				"--socket-addr=h=127.0.0.1:0",
				...options,
				`dist/${name}.capnp`,
			],
			{ cwd, env, stdio: ["ignore", "pipe", "inherit"] },
		);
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
