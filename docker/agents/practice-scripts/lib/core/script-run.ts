/**
 * The host's side of the process of a workflow package: how it starts, what it may read and how it stops.
 */
import { fork } from "node:child_process";
import { existsSync } from "node:fs";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import type { AbortReason, HostMessage } from "./ipc.ts";
import { UnratedError } from "./practice-script.ts";

const CHILD_HEAP_MB = 256;
/** Time reserved to settle a program and its requests. */
export const RETURN_MS = 5000;
const STOP_STEP_MS = 1000;
/** The most memory that one program process can hold on its heap. */
export const SCRIPT_HEAP_BYTES = CHILD_HEAP_MB * 1024 * 1024;

/** The most requests that one program can have open. */
export const MAX_IN_FLIGHT = 32;
export const MAX_ERROR_CHARS = 2000;
const MAX_OUTPUT_CHARS = 64 * 1024;

/** What starts a program's process: its Node flags, and how long it may run. */
export interface ProgramStart {
	execArgv: readonly string[];
	timeoutMs: number;
}

/** A program's process. It may run on another side of a trust boundary, so what it says is untrusted. */
export interface ProgramProcess {
	readonly connected: boolean;
	send: (message: HostMessage) => void;
	disconnect: () => void;
	kill: (signal?: "SIGTERM" | "SIGKILL") => void;
	onOutput: (listener: (chunk: Buffer) => void) => void;
	onMessage: (listener: (raw: unknown) => void) => void;
	/** `signal` names what killed the process, if a signal did. */
	onClose: (listener: (signal: string | null) => void) => void;
	onError: (listener: (failure: Error) => void) => void;
}

/** The program's process as a child of this one. */
export function forkedProgram(start: ProgramStart): ProgramProcess {
	const child = fork(
		path.join(import.meta.dirname, "../..", `child${path.extname(import.meta.filename)}`),
		[],
		{
			env: {},
			execArgv: [...start.execArgv],
			stdio: ["ignore", "pipe", "pipe", "ipc"],
			serialization: "advanced",
		},
	);
	const closed = Promise.withResolvers<string | null>();
	child.once("close", (_code, signal) => closed.resolve(signal));
	const exited = Promise.withResolvers<string | null>();
	child.once("exit", (_code, signal) => exited.resolve(signal));
	const outputClosed = Promise.all(
		[child.stdout, child.stderr].map(async (stream) => {
			if (stream !== null && !stream.closed) {
				const end = Promise.withResolvers<undefined>();
				stream.once("close", () => end.resolve(undefined));
				await end.promise;
			}
		}),
	);
	return {
		get connected() {
			return child.connected;
		},
		send: (message) => {
			child.send(message);
		},
		disconnect: () => {
			if (child.connected) {
				const disconnected = Promise.withResolvers<undefined>();
				child.once("disconnect", () => disconnected.resolve(undefined));
				child.disconnect();
				// Node can omit the child's close event after a parent-initiated IPC disconnect.
				void (async () => {
					const [signal] = await Promise.all([exited.promise, disconnected.promise, outputClosed]);
					closed.resolve(signal);
				})();
			}
		},
		kill: (signal = "SIGKILL") => {
			child.kill(signal);
		},
		onOutput: (listener) => {
			child.stdout?.on("data", listener);
			child.stderr?.on("data", listener);
		},
		onMessage: (listener) => {
			child.on("message", listener);
		},
		onClose: (listener) => {
			void (async () => listener(await closed.promise))();
		},
		onError: (listener) => {
			child.on("error", listener);
		},
	};
}

export interface ProcessClose {
	signal: string | null;
}

export const CLOSE_FAILURE =
	"the program did not close after IPC exit, IPC disconnect, SIGTERM, and SIGKILL";

/** The Node flags of a program's process: it reads the given folders, writes nothing and has a bounded heap. */
export const programFlags = (readable: readonly string[]): string[] => [
	"--permission",
	...readable.map((dir) => `--allow-fs-read=${dir}`),
	`--max-old-space-size=${CHILD_HEAP_MB}`,
];

/** Logs what the process prints, line by line and up to a bound. */
export function logOutput(child: ProgramProcess, name: string, log: (line: string) => void): void {
	let output = 0;
	child.onOutput((chunk) => {
		if (output >= MAX_OUTPUT_CHARS) {
			return;
		}
		const text = chunk.toString().slice(0, MAX_OUTPUT_CHARS - output);
		output += text.length;
		for (const line of text.split("\n")) {
			if (line !== "") {
				log(`  [${name}] ${line}`);
			}
		}
		if (output >= MAX_OUTPUT_CHARS) {
			log(`  [${name}] (more output is not logged)`);
		}
	});
}

/** The container can deny signals. Try the two child-owned exits before sending a signal. */
export async function stopProgram(
	child: ProgramProcess,
	closed: Promise<ProcessClose>,
): Promise<ProcessClose | null> {
	for (const step of [
		() => {
			if (child.connected) {
				child.send({ kind: "exit" });
			}
		},
		() => child.disconnect(),
		() => child.kill("SIGTERM"),
		() => child.kill("SIGKILL"),
	]) {
		try {
			step();
		} catch {
			// A failed stop can race with close. Observe close before trying the next step.
		}
		const timer = new AbortController();
		try {
			const result = await Promise.race([
				closed,
				sleep(STOP_STEP_MS, null, { signal: timer.signal }),
			]);
			if (result !== null) {
				return result;
			}
		} finally {
			timer.abort();
		}
	}
	return null;
}

export const messageOf = (error: unknown) =>
	error instanceof Error ? error.message : String(error);
export const cut = (text: string) => text.slice(0, MAX_ERROR_CHARS).toWellFormed();

/**
 * The folders a program's process may read: the toolkit install, the dependency folders that the
 * library resolves from, and the given inputs. In the image the dependencies are inside the install;
 * in a checkout they are above it.
 */
export function readableRoots(inputs: readonly string[]): string[] {
	const install = path.resolve(import.meta.dirname, "../..");
	// `@types/node` declares the permission API always present; without `--permission` it is undefined.
	const permission = process.permission as NodeJS.ProcessPermission | undefined;
	const dependencies: string[] = [];
	for (let dir = install; ; dir = path.dirname(dir)) {
		const candidate = path.join(dir, "node_modules");
		// Under the permission model a probe of an ungranted folder throws: a child gets only what the
		// host may read itself.
		if ((permission?.has("fs.read", candidate) ?? true) && existsSync(candidate)) {
			dependencies.push(candidate);
		}
		if (path.dirname(dir) === dir) {
			break;
		}
	}
	return [install, ...dependencies, ...inputs]
		.filter((dir) => dir !== "")
		.map((dir) => path.resolve(dir));
}

export function abortReasonOf(signal: AbortSignal): AbortReason {
	const reason: unknown = signal.reason;
	return reason instanceof UnratedError &&
		(reason.reason === "budget" || reason.reason === "cancelled")
		? reason.reason
		: "deadline";
}

/** Why a run that `signal` ended has no result. A program never hears `unavailable`: its abort stays a deadline. */
export function stopReasonOf(signal: AbortSignal) {
	const reason: unknown = signal.reason;
	return reason instanceof UnratedError && reason.reason === "unavailable"
		? "unavailable"
		: abortReasonOf(signal);
}
