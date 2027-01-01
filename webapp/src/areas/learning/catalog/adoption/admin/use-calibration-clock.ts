import { useEffect, useState } from "react";
import { useNow } from "@/lib/hooks/use-now";

/** Hide private checks at their deadline, even between ticks of the shared clock. */
export function useCalibrationClock(deadlines: (Date | undefined)[]) {
	const now = useNow();
	const [elapsed, advance] = useState(0);
	const current = Math.max(now, elapsed);
	let next = Infinity;
	for (const date of deadlines) {
		if (date && date.getTime() > current) {
			next = Math.min(next, date.getTime());
		}
	}
	useEffect(() => {
		if (!Number.isFinite(next)) {
			return;
		}
		const mountedAt = new Date();
		const delay = next - mountedAt.getTime();
		if (delay > 2_147_483_647) {
			return;
		}
		const timer = setTimeout(() => advance(next), Math.max(0, delay));
		return () => clearTimeout(timer);
	}, [next]);
	return current;
}
