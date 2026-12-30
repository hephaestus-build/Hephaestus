import { spawn, type ChildProcess } from "node:child_process";
import { once } from "node:events";
import { createRequire } from "node:module";
import path from "node:path";
import { createInterface } from "node:readline";
import { z } from "zod";

const cwd = path.resolve(import.meta.dirname, "..");
const binary =
	process.env.WORKERD ??
	z.object({ default: z.string() }).parse(createRequire(import.meta.url)("workerd")).default;
const port = z.int().min(1).max(65_535);
const listen = z.strictObject({ event: z.literal("listen"), socket: z.literal("h"), port });

export class Workers extends AsyncDisposableStack {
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

	async serve(name: string, options: string[] = [], env: NodeJS.ProcessEnv = {}) {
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
		const [first] = await this.ready(
			worker,
			once(lines, "line", { signal: AbortSignal.timeout(15_000) }),
		);
		return { worker, port: listen.parse(JSON.parse(z.string().parse(first))).port };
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
