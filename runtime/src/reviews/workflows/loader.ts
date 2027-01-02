import { RpcTarget } from "cloudflare:workers";
import { z } from "zod";
import { standardMethod } from "#src/reviews/workflows/standard.ts";
import type { Author } from "./author.ts";
import { draft } from "./graph/draft.ts";

const input = z.strictObject({ source: z.string(), payload: z.string() });
const reply = z.strictObject({ seq: z.int().positive(), result: z.string() });
class Bridge extends RpcTarget {
	socket: WebSocket;
	seq = 0;
	pending = new Map<number, (value: string) => void>();
	constructor(socket: WebSocket) {
		super();
		this.socket = socket;
	}
	async call(body: string) {
		if (
			typeof body !== "string" ||
			body.length > 1024 * 1024 ||
			this.seq >= 4096 ||
			this.pending.size >= 64
		) {
			throw new Error("RESOURCE_LIMIT");
		}
		this.seq += 1;
		const { seq } = this;
		this.socket.send(JSON.stringify({ seq, body }));
		const { promise, resolve } = Promise.withResolvers<string>();
		this.pending.set(seq, resolve);
		return promise;
	}
}

const loader = {
	async fetch(request: Request, env: { LOADER: WorkerLoader; PRELUDE: string }) {
		if (request.method === "POST" && new URL(request.url).pathname === "/compile") {
			const { publish } = await import("./graph/publish.ts");
			try {
				const body = draft.parse(await request.json());
				const data = "data" in body ? body.data : undefined;
				const source = body.source ?? standardMethod(data?.criteria ?? []);
				return Response.json({
					ok: true,
					value: {
						...publish("workflow.ts", source, body.declarations, data),
						dependencies: [],
					},
				});
			} catch (error) {
				const diagnostic = error instanceof SyntaxError ? error.message : undefined;
				return Response.json({ ok: false, reason: "invalid", diagnostic });
			}
		}
		const { 0: client, 1: socket } = new WebSocketPair();
		const bridge = new Bridge(socket);
		let started = false;
		socket.accept();
		async function receive(event: MessageEvent) {
			try {
				if (typeof event.data !== "string") {
					throw new Error("Invalid response");
				}
				const frame: unknown = JSON.parse(event.data);
				if (started) {
					const { seq, result } = reply.parse(frame);
					bridge.pending.get(seq)?.(result);
					bridge.pending.delete(seq);
					return;
				}
				started = true;
				const { source, payload } = input.parse(frame);
				const stub = env.LOADER.load({
					compatibilityDate: "2026-12-01",
					compatibilityFlags: ["nodejs_als"],
					mainModule: "author.js",
					modules: { "author.js": env.PRELUDE, "workflow.js": source },
					globalOutbound: null,
				});
				const output = await stub.getEntrypoint<Author>("Author").execute(payload, bridge);
				socket.send(JSON.stringify(output));
			} catch {
				socket.close(1011, "workflow failed");
			}
		}
		socket.addEventListener("message", (event) => {
			void receive(event);
		});
		return new Response(null, { status: 101, webSocket: client });
	},
};

export default loader;
