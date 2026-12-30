import { spawn } from "node:child_process";
import { existsSync, unlinkSync } from "node:fs";
import { createServer, connect, type Socket } from "node:net";
// One process per connection. A V8 heap failure or a synchronous loop must not stop the engine.
// The supervisor runs in a separate container with no service or provider credentials.
import { env } from "node:process";
import { setTimeout as delay } from "node:timers/promises";

let active = 0;
async function serve(socket: Socket) {
	if (active >= 4) {
		socket.end("HTTP/1.1 503 Busy\r\nConnection: close\r\n\r\n");
		return;
	}
	active += 1;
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
		active -= 1;
		socket.destroy();
		if (existsSync(path)) {
			unlinkSync(path);
		}
	});
	socket.on("error", () => {
		socket.destroy();
	});
	socket.once("close", () => {
		child.kill("SIGKILL");
	});
	for (let n = 0; n < 500 && !socket.destroyed && !existsSync(path); n += 1) {
		await delay(10);
	}
	if (socket.destroyed) {
		return;
	}
	const upstream = connect(path);
	upstream.on("error", () => {
		socket.destroy();
	});
	upstream.once("close", () => {
		socket.destroy();
	});
	socket.pipe(upstream).pipe(socket);
}
const server = createServer((socket) => {
	void serve(socket);
});
server.listen(Number(env.PORT ?? 8790), "127.0.0.1", () => {
	const address = server.address();
	if (address !== null && typeof address === "object") {
		process.send?.(address.port);
	}
});
