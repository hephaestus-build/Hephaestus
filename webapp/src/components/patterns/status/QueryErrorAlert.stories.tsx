import { QueryClient, QueryClientProvider, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { createReadQueryCache } from "@/runtime/tanstack-query/read-failure";
import { deferred } from "@/test/async";

import { queryLoadState } from "@/lib/panel-state";
import { QueryErrorAlert, type QueryErrorAlertProps } from "./QueryErrorAlert";

/**
 * The one failed-query surface, shared by every section that loads over the network.
 *
 * The HTTP status sets the severity, the guidance, and whether Retry is offered. A pending
 * Retry stays in place until the reads settle.
 *
 * The server's `detail` says what happened and is more specific than anything we can infer, so it
 * leads; the status-derived next step follows. Without a `detail`, the status supplies the cause.
 * Callers supply the title because only they know what the reader was doing. A "We could not load X"
 * title becomes "You do not have access to X" for a 403 and "We could not find X" for a 404, because
 * neither is a load failure.
 */
const meta = preview.meta({
	component: QueryErrorAlert,
	parameters: { layout: "padded" },
	args: {
		title: "We could not load the sync history",
		onRetry: fn(),
		pending: false,
	},
});

/** 503 — the server is having a bad time. Retrying is exactly right, so Retry is offered. */
export const ServiceUnavailable = meta.story({
	args: {
		error: { status: 503, detail: "The GitHub API is unavailable." },
	},
	play: async ({ args, canvas }) => {
		canvas.getByText("The GitHub API is unavailable. Try again in a moment.");
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(args.onRetry).toHaveBeenCalledTimes(1);
	},
});

const retryExampleKey = ["retry-example"];

function RetryExample({
	error,
	title,
	onRetry,
	response,
}: QueryErrorAlertProps & { response: Promise<void> }) {
	const query = useQuery({
		queryKey: retryExampleKey,
		queryFn: async ({ client, queryKey }) => {
			if ((client.getQueryState(queryKey)?.errorUpdateCount ?? 0) > 0) {
				await response;
			}
			throw error;
		},
	});
	const state = queryLoadState(query);
	if (state.status !== "error") {
		return null;
	}
	return (
		<QueryErrorAlert
			error={state.error}
			title={title}
			pending={state.pending}
			onRetry={() => {
				onRetry?.();
				state.onRetry();
			}}
		/>
	);
}

function RetryStory(props: QueryErrorAlertProps & { response: Promise<void> }) {
	const [client] = useState(
		() =>
			new QueryClient({
				queryCache: createReadQueryCache(),
				defaultOptions: { queries: { retry: false } },
			}),
	);
	return (
		<QueryClientProvider client={client}>
			<RetryExample {...props} />
		</QueryClientProvider>
	);
}

export const RetryPending = meta.story({
	args: {
		error: { status: 503, detail: "The service is starting." },
		onRetry: fn(),
	},
	play: async ({ args, mount }) => {
		const response = deferred();
		const canvas = await mount(<RetryStory {...args} response={response.promise} />);
		const retry = await canvas.findByRole("button", { name: "Retry" });
		retry.focus();
		try {
			await userEvent.keyboard("{Enter}");
			await expect(await canvas.findByRole("button", { name: "Retrying…" })).toBe(retry);
			await expect(retry).toHaveFocus();
			await expect(retry).toHaveAttribute("aria-disabled", "true");
			await userEvent.keyboard("{Enter}");
			await expect(args.onRetry).toHaveBeenCalledTimes(1);
		} finally {
			response.resolve();
		}
	},
});

/** On a page where more than one read can fail, the name of each Retry says what it loads again. */
export const NamedRetry = meta.story({
	args: { error: { status: 503 }, retrySubject: "sync history" },
	play: async ({ args, canvas }) => {
		const retry = canvas.getByRole("button", { name: "Retry (sync history)" });
		await expect(retry).toHaveTextContent(/^Retry$/u);
		await userEvent.click(retry);
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});

/** The name follows the visible label while the read runs again. */
export const NamedRetryPending = meta.story({
	args: { error: { status: 503 }, retrySubject: "sync history", pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying… (sync history)" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A detail that already says to try again is shown alone, with no second instruction after it. */
export const ServerFaultWithOwnInstruction = meta.story({
	args: {
		title: "Couldn’t load the sync history",
		error: {
			status: 500,
			detail:
				"We could not finish that. Try again. If it keeps failing, contact your instance operator.",
		},
	},
	play: async ({ args, canvas }) => {
		canvas.getByText(args.title);
		canvas.getByText(
			"We could not finish that. Try again. If it keeps failing, contact your instance operator.",
		);
		await expect(canvas.queryByText(/Try again in a moment/u)).not.toBeInTheDocument();
	},
});

/**
 * 403 — the reader isn't allowed. Retrying re-asks a question already answered, so the button is
 * withheld even though the caller passed `onRetry`, and the copy points at the actual way out.
 */
export const Forbidden = meta.story({
	args: {
		title: "Couldn’t load the sync history",
		error: { status: 403, detail: "You are not an admin of this workspace." },
	},
	play: async ({ canvas }) => {
		canvas.getByText(
			"You are not an admin of this workspace. Ask a workspace admin or instance admin for access.",
		);
		canvas.getByText("You do not have access to the sync history");
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});

export const ForbiddenWhileRetryPending = meta.story({
	args: {
		error: { status: 403, detail: "You are not an admin of this workspace." },
		pending: true,
	},
	play: async ({ canvas }) => {
		canvas.getByText("You do not have access to the sync history");
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** 404 — deleted in another tab, most likely. A reload helps; a retry doesn't. */
export const NotFound = meta.story({
	args: {
		error: { status: 404, detail: "This connection no longer exists." },
	},
	play: async ({ canvas }) => {
		canvas.getByText(
			"This connection no longer exists. It may have been deleted or moved. Go back to continue.",
		);
		canvas.getByText("We could not find the sync history");
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});

/**
 * 404 with the server's generic detail: the title already says it was not found, so the alert
 * says what to do once instead of three times.
 */
export const NotFoundGenericDetail = meta.story({
	args: {
		title: "Couldn’t load the sync history",
		error: {
			status: 404,
			detail:
				"We could not find that review. It may have been deleted. Reload the page to see what is current.",
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("We could not find the sync history");
		await expect(
			canvas.getByText("It may have been deleted or moved. Go back to continue."),
		).toBeVisible();
		await expect(canvas.queryByText(/Reload the page/u)).not.toBeInTheDocument();
	},
});

/**
 * 409 — usually not an error at all. Something else got there first, which is a warning, not a
 * failure, and re-asking would get the same answer.
 */
export const Conflict = meta.story({
	args: {
		title: "We could not start the sync",
		error: { status: 409, detail: "A sync is already running for this connection." },
	},
	play: async ({ canvas }) => {
		canvas.getByText(/a sync is already running/iu);
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});

/** 429 — a real "try again", just not yet. Retry stays, severity drops to a warning. */
export const RateLimited = meta.story({
	args: {
		error: { status: 429, detail: "Rate limit exceeded" },
	},
	play: async ({ canvas }) => {
		// The server's detail carries no terminal punctuation; the alert must terminate it before
		// appending the next step rather than run the two together as "Rate limit exceeded Wait…".
		canvas.getByText("Rate limit exceeded. Wait a moment, then try again.");
		canvas.getByRole("button", { name: /retry/iu });
	},
});

/** Retry keeps the focus of the press that met the limit, and it refuses another press. */
export const RetryDisabled = meta.story({
	args: { error: { status: 429 }, retryDisabled: true, onRetry: fn() },
	play: async ({ args, canvas }) => {
		const retry = canvas.getByRole("button", { name: "Retry" });
		await expect(retry).toHaveAttribute("aria-disabled", "true");
		retry.focus();
		await expect(retry).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onRetry).not.toHaveBeenCalled();
	},
});

/** 401 — the session lapsed. Nothing to retry; sign in again. */
export const Unauthorized = meta.story({
	args: {
		error: { status: 401, title: "Unauthorized" },
	},
	play: async ({ canvas }) => {
		canvas.getByText("Your session has expired. Sign in again to continue.");
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});

/**
 * 400 — the server rejected the request itself, so an identical retry is rejected identically.
 */
export const BadRequest = meta.story({
	args: {
		error: { status: 400, detail: "nameWithOwner must be in owner/name form." },
	},
	play: async ({ canvas }) => {
		canvas.getByText("nameWithOwner must be in owner/name form. Reload the page and try again.");
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});

/** 400 whose detail is the server's diagnostics: a Java type name says nothing the reader can act on. */
export const BadRequestWithInternalDetail = meta.story({
	args: {
		error: {
			status: 400,
			detail:
				"Could not deserialize string to java type: class de.tum.cit.aet.hephaestus.agent.job.ReviewJobInput.",
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("The request was not accepted. Reload the page and try again.");
		await expect(canvas.queryByText(/ReviewJobInput/u)).not.toBeInTheDocument();
	},
});

/**
 * No status at all — the request never reached a server (offline, DNS, CORS, abort). This is the one
 * unknown where retrying is the right guess, so Retry is offered.
 */
export const NetworkFailure = meta.story({
	args: {
		error: new TypeError("Failed to fetch"),
	},
	play: async ({ canvas }) => {
		canvas.getByText("Check your connection, then try again.");
		canvas.getByRole("button", { name: /retry/iu });
	},
});

export const ReflowWithLongDetail = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	args: {
		title: "We could not load the instance delivery state",
		error: {
			status: 503,
			detail:
				"https://status.example.invalid/incidents/instance-delivery-state-could-not-be-verified-without-convenient-breakpoints",
		},
	},
});

/**
 * The server said nothing useful. The status supplies the cause and the next step rather than a
 * generic "We could not finish that" that would only repeat.
 */
export const NoServerDetail = meta.story({
	args: {
		error: { status: 500 },
	},
	play: async ({ canvas }) => {
		canvas.getByText("The server had a problem. Try again in a moment.");
	},
});

/** A caller that omits `onRetry` gets no button, whatever the status says. */
export const NoRetryHandler = meta.story({
	args: {
		error: { status: 503, detail: "The GitHub API is unavailable." },
		onRetry: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});

/**
 * A failed request interrupts in every tone: a 401, a 409 or a 429 has the warning tone and still
 * arrives as an alert, so a person who pressed Save hears why nothing happened.
 */
export const WarningToneStillInterrupts = meta.story({
	args: { error: { status: 429 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the sync history");
	},
});
