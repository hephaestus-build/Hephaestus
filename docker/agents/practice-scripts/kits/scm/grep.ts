import { spawn } from "node:child_process";
import { createInterface } from "node:readline";
import { setTimeout as sleep } from "node:timers/promises";

/**
 * Runs a search and hands over each line of its output until `onLine` says stop. In the sandbox the search runs on the
 * tools side, so this may be another process's answer: a line is parsed and bounded like any other.
 */
export type LineRunner = (
	argv: readonly string[],
	onLine: (line: string) => boolean,
	signal?: AbortSignal,
) => Promise<void>;

/** The search as a child of this process. */
export const spawnedLines: LineRunner = async (argv, onLine, signal) => {
	signal?.throwIfAborted();
	const [command, ...commandArgs] = argv;
	if (command === undefined || command === "") {
		throw new Error("grep command is empty");
	}
	const child = spawn(command, commandArgs, {
		stdio: ["ignore", "pipe", "ignore"],
		signal,
	});
	let stoppedEarly = false;
	let failure: Error | undefined;
	const closed = Promise.withResolvers<number | null>();
	// A signal can be refused even after an earlier stop failed. Consume errors until the child closes.
	child.on("error", (error) => {
		failure ??= error;
	});
	child.once("close", closed.resolve);
	const lines = createInterface({ input: child.stdout, crlfDelay: Infinity });
	const stopping = Promise.withResolvers<undefined>();
	const closeOutput = () => {
		lines.close();
		child.stdout.destroy();
	};
	const stopReading = () => {
		closeOutput();
		stopping.resolve(undefined);
	};
	signal?.addEventListener("abort", stopReading, { once: true });

	try {
		for await (const line of lines) {
			if (signal?.aborted === true) {
				break;
			}
			if (!onLine(line)) {
				stoppedEarly = true;
				// Closing the pipe releases a writer even if the sandbox denies the signal.
				stopReading();
				try {
					child.kill();
				} catch {
					// The closed pipe still stops a writer when the signal fails.
				}
				break;
			}
		}
		const code = await Promise.race([closed.promise, stopping.promise]);
		if (code === undefined) {
			// A quiet child can outlive its pipe. Keep this wait shorter than the host's request drain.
			const timer = new AbortController();
			try {
				await Promise.race([closed.promise, sleep(1000, undefined, { signal: timer.signal })]);
			} finally {
				timer.abort();
			}
		}
		signal?.throwIfAborted();
		if (stoppedEarly) {
			return;
		}
		if (failure !== undefined) {
			throw failure;
		}
		if (code !== 0 && code !== 1) {
			throw new Error(`grep exited with status ${String(code)}`);
		}
	} catch (error) {
		signal?.throwIfAborted();
		throw error;
	} finally {
		signal?.removeEventListener("abort", stopReading);
		closeOutput();
		child.unref();
	}
};
