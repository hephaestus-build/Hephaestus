import { spawn } from "node:child_process";
import { once } from "node:events";
import { existsSync, unlinkSync } from "node:fs";
import { createServer, connect, type Socket } from "node:net";
// One process per connection. A V8 heap failure or a synchronous loop must not stop the engine.
// The supervisor runs in a separate container with no service or provider credentials.
import { env } from "node:process";
import { setTimeout as delay } from "node:timers/promises";

const PLACES = 4;
interface Level {
	active: number;
	waiting: Socket[];
}
// A workflow keeps its place while a workflow that it calls runs. One pool for both could fill with callers
// that wait for each other. The path of the request names the level.
const levels = new Map<string, Level>();
function next(level: Level) {
	while (level.active < PLACES) {
		const socket = level.waiting.shift();
		if (!socket) {
			return;
		}
		if (!socket.destroyed) {
			void run(socket, level);
		}
	}
}
/** The file of a socket exists before its worker accepts a connection. */
async function reach(path: string, socket: Socket) {
	while (!socket.destroyed) {
		const upstream = connect(path);
		try {
			await once(upstream, "connect");
			return upstream;
		} catch {
			await delay(10);
		}
	}
}
async function run(socket: Socket, level: Level) {
	level.active += 1;
	const path = `/tmp/worker-${crypto.randomUUID()}`;
	const child = spawn(
		"/usr/bin/prlimit",
		[
			"--cpu=10",
			"--core=0",
			"--",
			env.WORKERD ?? "/usr/local/bin/workerd",
			"serve",
			"--experimental",
			"-I",
			"dist",
			`--socket-addr=h=unix:${path}`,
			"dist/loader.capnp",
		],
		{ env: {}, stdio: "ignore" },
	);
	const timer = setTimeout(() => {
		child.kill("SIGKILL");
	}, 30 * 60_000);
	child.once("error", () => {
		socket.destroy();
	});
	child.once("close", () => {
		clearTimeout(timer);
		level.active -= 1;
		socket.destroy();
		if (existsSync(path)) {
			unlinkSync(path);
		}
		next(level);
	});
	socket.once("close", () => {
		child.kill("SIGKILL");
	});
	const upstream = await reach(path, socket);
	if (!upstream) {
		return;
	}
	upstream.on("error", () => {
		socket.destroy();
	});
	upstream.once("close", () => {
		socket.destroy();
	});
	socket.pipe(upstream).pipe(socket);
}
const server = createServer((socket) => {
	socket.on("error", () => {
		socket.destroy();
	});
	socket.once("data", (start: Buffer) => {
		socket.pause();
		socket.unshift(start);
		const name = start.toString("latin1").split(" ", 2)[1] ?? "";
		const level = levels.get(name) ?? { active: 0, waiting: [] };
		levels.set(name, level);
		level.waiting.push(socket);
		next(level);
	});
});
// The first process of a container ignores a signal without a handler, and the Pod then waits for its whole stop time.
process.once("SIGTERM", () => {
	process.exit();
});
server.listen(Number(env.PORT ?? 8790), "127.0.0.1", () => {
	const address = server.address();
	if (address !== null && typeof address === "object") {
		process.send?.(address.port);
	}
});
