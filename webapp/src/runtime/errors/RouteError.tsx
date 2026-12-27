import { type ErrorComponentProps, useRouter } from "@tanstack/react-router";

import { PageError, type PageErrorProps } from "@/components/patterns/status/PageError";
import { problemIsRetryable, problemStatusOf, requestIdOf } from "@/lib/problem-detail";

import { isStaleBuildError } from "./stale-build";

/**
 * What a route shows when its `beforeLoad`, loader or component throws. It names the cause when the
 * error carries a status, and offers Retry only for a failure that running the route again can fix.
 * The error's own message is never shown: it can carry data the reader should not see.
 */
export function RouteError({ error }: Pick<ErrorComponentProps, "error">) {
	const router = useRouter();
	const status = problemStatusOf(error);
	let state: PageErrorProps;
	if (isStaleBuildError(error)) {
		// The automatic reloads (`preload-error.ts`, TanStack Router's lazy route) did not help or did not
		// run, so the reader reloads.
		state = {
			cause: "outdated",
			onReload: () => {
				window.location.reload();
			},
		};
	} else if (status === 404) {
		state = { cause: "not-found" };
	} else if (status === 403) {
		state = { cause: "no-access" };
	} else if (problemIsRetryable(error)) {
		// `invalidate` loads the route again and resets the boundary; `reset` alone would only
		// render it again with the loader's error still in place.
		state = {
			cause: "failed",
			onRetry: () => {
				void router.invalidate();
			},
			reference: requestIdOf(error),
		};
	} else {
		state = { cause: "failed", reference: requestIdOf(error) };
	}
	// `PageError` owns the rule: an error is an alert, a missing page is not.
	return state.cause === "not-found" ? (
		<PageError {...state} />
	) : (
		<div role="alert" className="flex flex-1 flex-col">
			<PageError {...state} />
		</div>
	);
}
