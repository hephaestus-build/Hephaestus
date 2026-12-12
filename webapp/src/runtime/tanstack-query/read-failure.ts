import { QueryCache } from "@tanstack/react-query";

export function createReadQueryCache() {
	const cache = new QueryCache();
	const errors = new WeakMap<object, { error: unknown }>();

	cache.subscribe((event) => {
		if (event.type !== "updated") {
			return;
		}
		const { query, action } = event;
		const { status } = query.state;
		const data: unknown = query.state.data;
		if (action.type === "fetch" && status === "pending") {
			// TanStack Query clears the error when a fetch starts with no data.
			// The setState event preserves the fetch status and cannot enter this branch.
			const previous = errors.get(query);
			if (previous !== undefined) {
				query.setState({ status: "error", error: previous.error });
			}
		} else if (status === "error" && data === undefined) {
			const error: unknown = query.state.error;
			errors.set(query, { error });
		} else {
			errors.delete(query);
		}
	});

	return cache;
}
