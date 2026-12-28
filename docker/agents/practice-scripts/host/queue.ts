export function agentQueue(limit: number) {
	let active = 0;
	const waiting: (() => void)[] = [];
	return async function queue<T>(signal: AbortSignal, run: () => Promise<T>): Promise<T> {
		signal.throwIfAborted();
		if (active >= limit) {
			const ready = Promise.withResolvers<undefined>();
			const start = () => ready.resolve(undefined);
			waiting.push(start);
			const cancelled = () => {
				const index = waiting.indexOf(start);
				if (index !== -1) {
					waiting.splice(index, 1);
				}
				ready.reject(signal.reason);
			};
			signal.addEventListener("abort", cancelled, { once: true });
			try {
				await ready.promise;
			} finally {
				signal.removeEventListener("abort", cancelled);
			}
		} else {
			active += 1;
		}
		try {
			signal.throwIfAborted();
			return await run();
		} finally {
			const next = waiting.shift();
			if (next === undefined) {
				active -= 1;
			} else {
				next();
			}
		}
	};
}
