import { z } from "zod";
import type { Reason } from "#src/contract/kit.ts";
import { InterruptedError } from "./interrupted.ts";
import { reason } from "./schema.ts";

const fallback = (value: unknown) => reason.safeParse(value).data ?? "WORKFLOW_FAILED";
const frame = z.union([
	z.strictObject({ seq: z.int().positive(), body: z.string().max(1_048_576) }),
	z.strictObject({ output: z.string().max(1_048_576) }),
	z.strictObject({ failure: reason }),
]);
export class WorkflowError extends Error {
	reason: Reason;
	constructor(code: Reason, options?: ErrorOptions) {
		super(code, options);
		this.name = "WorkflowError";
		this.reason = code;
	}
}
export const code = (e: unknown) =>
	e instanceof WorkflowError ? e.reason : fallback(e instanceof Error ? e.message : "");

/** The executor holds the request until it has a place. While its container starts, it refuses the connection. */
async function connected(executor: Fetcher, level: number) {
	for (let left = 60; ; left -= 1) {
		try {
			return await executor.fetch(`http://executor/${level}`, {
				headers: { Upgrade: "websocket" },
			});
		} catch (error) {
			if (left === 0) {
				throw error;
			}
			await scheduler.wait(1000);
		}
	}
}

export async function execute(
	executor: Fetcher,
	level: number,
	source: string,
	payload: object,
	handler: (value: unknown) => Promise<unknown>,
) {
	const response = await connected(executor, level);
	const socket = response.webSocket;
	if (!socket) {
		throw new WorkflowError("RESOURCE_LIMIT");
	}
	try {
		socket.accept();
		const { promise, resolve, reject } = Promise.withResolvers<unknown>();
		let seq = 0;
		const failed = () => reject(new WorkflowError("RESOURCE_LIMIT"));
		socket.addEventListener("close", failed);
		socket.addEventListener("error", failed);
		const receive = async (event: MessageEvent) => {
			try {
				if (typeof event.data !== "string") {
					failed();
					return;
				}
				const msg = frame.parse(JSON.parse(event.data));
				if ("failure" in msg) {
					reject(new WorkflowError(msg.failure));
					return;
				}
				if ("output" in msg) {
					const output: unknown = JSON.parse(msg.output);
					resolve(output);
					return;
				}
				if (msg.seq !== (seq += 1)) {
					failed();
					return;
				}
				const value: unknown = JSON.parse(msg.body);
				let result;
				try {
					result = { ok: true, value: (await handler(value)) ?? null };
				} catch (error) {
					if (error instanceof InterruptedError) {
						reject(error);
						return;
					}
					result = { ok: false, reason: code(error) };
				}
				socket.send(JSON.stringify({ seq: msg.seq, result: JSON.stringify(result) }));
			} catch {
				failed();
			}
		};
		socket.addEventListener("message", (event) => {
			void receive(event);
		});
		socket.send(JSON.stringify({ source, payload: JSON.stringify(payload) }));
		return await promise;
	} finally {
		if (socket.readyState === 1) {
			socket.close();
		}
	}
}
