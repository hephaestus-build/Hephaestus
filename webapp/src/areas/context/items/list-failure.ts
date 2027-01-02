import { combineReadFailures, type PanelState } from "@/lib/panel-state";

type Read = NonNullable<Parameters<typeof combineReadFailures>[0][number]>;

/**
 * One alert and one Retry for one failure: a list that failed says it, also for the numbers over it.
 * Its Retry reads the failed numbers again, which stay out of the page until then.
 */
export function listWithNumbers<TReady>(
	list: PanelState<TReady>,
	listRead: Read,
	numberReads: readonly Read[],
) {
	const failure =
		list.status === "error" ? combineReadFailures([listRead, ...numberReads]) : undefined;
	return {
		list: failure ?? list,
		showNumbers: failure === undefined || !numberReads.some((read) => read.isError),
	};
}
