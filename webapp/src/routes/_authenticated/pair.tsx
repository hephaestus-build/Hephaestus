import {
	type QueryClient,
	skipToken,
	useMutation,
	useMutationState,
	useQuery,
	useQueryClient,
	type QueryFilters,
} from "@tanstack/react-query";
import { createFileRoute, useLocation } from "@tanstack/react-router";
// oxlint-disable-next-line no-restricted-imports -- The deadline effect depends on a stable cache key.
import { useEffect, useMemo, useState } from "react";
import { z } from "zod";

import { getHostPairingQueryKey } from "@/api/@tanstack/react-query.gen";
import { approveHostPairing, getHostPairing, refuseHostPairing } from "@/api/sdk.gen";
import type { CurrentUserView, InstalledClientKind } from "@/api/types.gen";
import {
	PairingApprovalPage,
	type PairingApprovalPageProps,
	type PairingApprovalState,
} from "@/areas/accounts/signin/PairingApprovalPage";
import { loginProvider } from "@/domain/integrations/login";
import { isRecord } from "@/lib/is-record";
import { isProblemType, problemIsRetryable } from "@/lib/problem-detail";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import { useAuth } from "@/runtime/auth/AuthContext";
import { currentUserQueryOptions } from "@/runtime/auth/guard";
import { redirectToLogin } from "@/runtime/auth/session-expiry";
import { QUERY_STALE_TIME_MS, retryQuery } from "@/runtime/tanstack-query/query-defaults";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/iu;
const codeChoices = z
	.array(z.string())
	.length(3)
	.refine((codes) => new Set(codes).size === 3);

// The parent route signs the account in and returns it to this address.
export const Route = createFileRoute("/_authenticated/pair")({
	staticData: { surface: "auth" },
	head: () => ({
		meta: [
			{ title: pageTitle("Connect an editor") },
			{ name: "robots", content: "noindex, nofollow" },
		],
	}),
	validateSearch: (search): { request?: string } => ({
		request:
			typeof search.request === "string" && UUID.test(search.request)
				? search.request.toLowerCase()
				: undefined,
	}),
	component: PairRoute,
});

function PairRoute() {
	const { request } = Route.useSearch();
	if (request === undefined) {
		return <PairingApprovalPage state={{ step: "no-request" }} />;
	}
	return <PairAccount key={request} request={request} />;
}

async function readFreshIdentity(queryClient: QueryClient, returnTo: string) {
	const options = currentUserQueryOptions();
	// A request already in flight could have left under the previous browser session.
	await queryClient.cancelQueries({ queryKey: options.queryKey, exact: true });
	try {
		return await queryClient.query({ ...options, staleTime: 0 });
	} catch (error) {
		if (error instanceof Error && error.cause instanceof Response && error.cause.status === 401) {
			redirectToLogin(queryClient, returnTo);
			return null;
		}
		throw error;
	}
}

function PairAccount({ request }: { request: string }) {
	const { userProfile } = useAuth();
	const queryClient = useQueryClient();
	const returnTo = useLocation({ select: (location) => location.href });
	const readIdentity = async () => readFreshIdentity(queryClient, returnTo);
	const refresh = useMutation({
		mutationFn: async () => {
			const identity = await readIdentity();
			if (identity === null) {
				return null;
			}
			const account = String(identity.id);
			const readKey = pairingReadKey(request, account);
			queryClient.removeQueries({ queryKey: pairingProgressKey(readKey), exact: true });
			await queryClient.resetQueries({ queryKey: readKey, exact: true });
			return account;
		},
		retry: false,
	});

	if (refresh.isPending || refresh.data === null || userProfile === undefined) {
		return <PairingApprovalPage state={{ step: "loading" }} />;
	}
	if (refresh.isError) {
		return (
			<PairingApprovalPage
				state={{
					step: "error",
					error: refresh.error,
					pending: false,
					onRetry: () => refresh.mutate(),
				}}
			/>
		);
	}
	const name = userProfile.username || userProfile.name || userProfile.email || userProfile.id;
	const registration = loginProvider(userProfile.identityProvider);
	const provider = registration.recognized ? registration.name : "";
	return (
		<PairRequest
			key={`${userProfile.id}:${refresh.submittedAt}`}
			account={userProfile.id}
			accountView={{
				name: provider === "" ? name : `${name} on ${provider}`,
				refusal: refresh.data === userProfile.id ? "ACCOUNT_CHANGED" : undefined,
			}}
			request={request}
			readIdentity={readIdentity}
			onAccountChanged={refresh.mutateAsync}
		/>
	);
}

class PairingRequestError extends Error {
	readonly status: number | undefined;
	readonly retryAt: Date | undefined;

	constructor(problem: unknown, response: Response | undefined) {
		super("The pairing request failed", { cause: problem });
		this.name = "PairingRequestError";
		this.status = response?.status;
		// The pairing endpoints send delta seconds in Retry-After.
		const retryAfter = response?.headers.get("Retry-After");
		if (this.status === 429 && retryAfter != null && /^\d+$/u.test(retryAfter)) {
			const deadline = new Date();
			deadline.setTime(deadline.getTime() + Number(retryAfter) * 1000);
			if (Number.isFinite(deadline.getTime())) {
				this.retryAt = deadline;
			}
		}
	}

	isUnavailable(): boolean {
		return this.status === 404 && isProblemType(this.cause, "pairing-unavailable");
	}

	isAccountChanged(): boolean {
		return this.status === 409 && isProblemType(this.cause, "account-changed");
	}
}

type RequestRefusal = Extract<PairingApprovalState, { step: "request" }>["refusal"];

function refusalOf(error: unknown): RequestRefusal {
	if (error === null) {
		return undefined;
	}
	if (error instanceof PairingRequestError) {
		if (error.isAccountChanged()) {
			return undefined;
		}
		if (isProblemType(error.cause, "account-not-active")) {
			return { reason: "ACCOUNT_NOT_ACTIVE" };
		}
		if (error.status === 429) {
			return {
				reason: isProblemType(error.cause, "attempt-limit") ? "ATTEMPT_LIMIT" : "RATE_LIMITED",
				retryAt: error.retryAt,
			};
		}
		if (error.status === 409) {
			return { reason: "REQUEST_CHANGED" };
		}
	}
	return { reason: "FAILED" };
}

type Answer =
	| { kind: "approve"; userCode: string; clientKind: InstalledClientKind }
	| { kind: "refuse"; clientKind: InstalledClientKind };

const UNAVAILABLE = { step: "unavailable" } as const;
type Outcome =
	| { step: "approved" | "refused"; clientKind: InstalledClientKind }
	| typeof UNAVAILABLE;

interface Backoff {
	kind: "backoff";
	error: PairingRequestError;
	retryAt: Date;
	phase: "scheduled" | "waiting" | "elapsed";
}
type Progress = Backoff | { kind: "outcome"; outcome: Outcome } | null;

function isWaiting(
	progress: Progress | undefined,
): progress is Backoff & { phase: "scheduled" | "waiting" } {
	return progress?.kind === "backoff" && progress.phase !== "elapsed";
}

function pairingReadKey(request: string, account: string) {
	return [...getHostPairingQueryKey({ path: { pairingId: request } }), account] as const;
}

function pairingProgressKey(readKey: ReturnType<typeof pairingReadKey>) {
	return [...readKey, "progress"] as const;
}

function PairRequest({
	account,
	accountView,
	request,
	readIdentity,
	onAccountChanged,
}: {
	account: string;
	accountView: NonNullable<PairingApprovalPageProps["account"]>;
	request: string;
	readIdentity: () => Promise<CurrentUserView | null>;
	onAccountChanged: () => Promise<unknown>;
}) {
	const queryClient = useQueryClient();
	const path = { pairingId: request };
	const pairingKey = getHostPairingQueryKey({ path });
	const { readKey, progressKey } = useMemo(() => {
		const key = pairingReadKey(request, account);
		return { readKey: key, progressKey: pairingProgressKey(key) };
	}, [account, request]);
	const answerKey = [...pairingKey, "answer"] as const;
	const [selection, setSelection] = useState(0);
	// An answer or a backoff outlasts the route and belongs to this account and request.
	const { data: progress } = useQuery<Progress>({
		queryKey: progressKey,
		queryFn: skipToken,
		gcTime: Infinity,
	});
	const outcome = progress?.kind === "outcome" ? progress.outcome : undefined;
	const waiting = isWaiting(progress);
	const readProgress = () => queryClient.getQueryData<Progress>(progressKey);
	const canRead = () => !isWaiting(readProgress());
	const [elapsedAtMount] = useState(() => {
		const cached = readProgress();
		if (cached?.kind === "backoff" && cached.phase === "waiting" && cached.retryAt <= new Date()) {
			return cached;
		}
		return null;
	});
	const backOff = (error: PairingRequestError, readAgain: boolean, readBackoff?: Progress) => {
		const { retryAt } = error;
		if (retryAt === undefined) {
			return;
		}
		queryClient.setQueryData<Progress>(progressKey, (current) => {
			if (current?.kind === "outcome") {
				return current;
			}
			const phase =
				readAgain || (current?.phase === "scheduled" && current !== readBackoff)
					? "scheduled"
					: "waiting";
			if (isWaiting(current) && current.retryAt > retryAt) {
				return { ...current, phase };
			}
			return { kind: "backoff", error, retryAt, phase };
		});
	};
	const settle = (settled: Outcome) => {
		queryClient.setQueryData<Progress>(progressKey, () => ({ kind: "outcome", outcome: settled }));
		queryClient.removeQueries({ queryKey: readKey, exact: true });
	};
	// An account switch can leave a read from before the answer. Recheck it while answers are blocked.
	const recheckOtherAccounts = async () => {
		const otherReads: QueryFilters = {
			queryKey: pairingKey,
			predicate: ({ queryKey }) =>
				queryKey.length === readKey.length && queryKey.at(-1) !== account,
		};
		await queryClient.cancelQueries(otherReads);
		await queryClient.invalidateQueries(otherReads);
	};
	const answer = useMutation({
		mutationKey: answerKey,
		meta: { account },
		mutationFn: async (choice: Answer) => {
			const expectedAccountId = Number(account);
			const identity = await readIdentity();
			if (identity === null) {
				return false;
			}
			const currentAccount = String(identity.id);
			if (currentAccount !== account) {
				void queryClient.invalidateQueries({
					queryKey: pairingReadKey(request, currentAccount),
					exact: true,
				});
				return false;
			}
			if (!canRead()) {
				return false;
			}
			const { error, response } =
				choice.kind === "approve"
					? await approveHostPairing({
							path,
							body: { expectedAccountId, userCode: choice.userCode },
						})
					: await refuseHostPairing({ path, body: { expectedAccountId } });
			if (response?.ok !== true) {
				throw new PairingRequestError(error, response);
			}
			return true;
		},
		retry: false,
		onSuccess: async (sent, choice) => {
			if (sent) {
				settle({
					step: choice.kind === "approve" ? "approved" : "refused",
					clientKind: choice.clientKind,
				});
				await recheckOtherAccounts();
			}
		},
		onError: async (error) => {
			if (!(error instanceof PairingRequestError)) {
				return;
			}
			if (error.isAccountChanged()) {
				try {
					await onAccountChanged();
				} catch {
					// The account refresh shows its own error and Retry action.
				}
				return;
			}
			if (error.isUnavailable()) {
				// A wrong pick and a request that closed before the answer have the same server reply.
				settle(UNAVAILABLE);
				await recheckOtherAccounts();
			} else if (error.status === 429) {
				backOff(error, true);
			} else if (error.status === 409) {
				setSelection((previous) => previous + 1);
				void queryClient.resetQueries({ queryKey: readKey, exact: true });
			} else if (error.status === undefined || error.status >= 500) {
				// The answer may have arrived even though the browser did not get confirmation.
				void queryClient.resetQueries({ queryKey: readKey, exact: true });
				await recheckOtherAccounts();
			}
		},
	});
	const [pendingAnswer] = useMutationState({
		filters: { mutationKey: answerKey, exact: true, status: "pending" },
		select: ({ meta, state }): "other" | Answer["kind"] => {
			if (meta?.account !== account) {
				return "other";
			}
			return isRecord(state.variables) && state.variables.kind === "refuse" ? "refuse" : "approve";
		},
	});
	const pending = pendingAnswer === "other" ? undefined : pendingAnswer;
	const pairing = useQuery({
		queryKey: readKey,
		// The generated query function throws only the problem body. The SDK keeps Retry-After.
		queryFn: async ({ signal }) => {
			const previous = readProgress();
			// An explicit invalidation can bypass the focus and mount options.
			if (
				isWaiting(previous) &&
				(previous.retryAt > new Date() ||
					(previous.phase === "waiting" && previous !== elapsedAtMount))
			) {
				throw previous.error;
			}
			const result = await getHostPairing({ path, signal });
			signal.throwIfAborted();
			if (result.data !== undefined) {
				if (!codeChoices.safeParse(result.data.codeChoices).success) {
					throw new SyntaxError("Expected three distinct pairing codes");
				}
				if (previous?.kind === "backoff" && previous.phase === "elapsed") {
					queryClient.setQueryData<Progress>(progressKey, (current) =>
						current === previous ? null : current,
					);
				}
				return { step: "request", request: result.data } as const;
			}
			const error = new PairingRequestError(result.error, result.response);
			if (error.isUnavailable()) {
				return UNAVAILABLE;
			}
			if (error.status === 429) {
				backOff(
					error,
					previous == null && queryClient.getQueryData(readKey) !== undefined,
					previous,
				);
			}
			throw error;
		},
		enabled: outcome === undefined && pending === undefined,
		staleTime: ({ state }) => (state.data?.step === "unavailable" ? "static" : QUERY_STALE_TIME_MS),
		refetchOnMount: canRead,
		refetchOnWindowFocus: canRead,
		refetchOnReconnect: canRead,
		retryOnMount: canRead(),
		retry: (failures, error) =>
			!(error instanceof SyntaxError) &&
			!(error instanceof PairingRequestError && error.status === 429) &&
			retryQuery(failures, error),
	});
	const { refetch } = pairing;
	const unavailable = pairing.data?.step === "unavailable";
	useEffect(() => {
		if (!isWaiting(progress) || unavailable || pending !== undefined) {
			return;
		}
		let timer: ReturnType<typeof setTimeout> | undefined;
		let stopWatching: (() => void) | undefined;
		const lifetime = new AbortController();
		const isCurrentBackoff = () =>
			!lifetime.signal.aborted && queryClient.getQueryData(progressKey) === progress;
		const finishBackoff = (next: Progress) => {
			queryClient.setQueryData<Progress>(progressKey, (current) =>
				current === progress ? next : current,
			);
		};
		const elapsed = { ...progress, phase: "elapsed" } as const;
		const refreshAtDeadline = async () => {
			// With no cached data, cancelRefetch alone can still join the older GET.
			await queryClient.cancelQueries({ queryKey: readKey, exact: true });
			if (!isCurrentBackoff()) {
				return;
			}
			const cache = queryClient.getQueryCache();
			const read = cache.find({ queryKey: readKey, exact: true });
			// A later invalidation can replace this fetch. Follow the query until a read settles.
			stopWatching = cache.subscribe((event) => {
				if (event.type !== "updated" || event.query !== read || !isCurrentBackoff()) {
					return;
				}
				if (event.action.type === "success" && event.action.manual !== true) {
					finishBackoff(null);
				} else if (event.action.type === "error") {
					finishBackoff(elapsed);
				}
			});
			void refetch({ cancelRefetch: true });
		};
		const releaseAtDeadline = () => {
			if (!isCurrentBackoff()) {
				return;
			}
			const now = new Date();
			const remaining = progress.retryAt.getTime() - now.getTime();
			if (remaining > 0) {
				// A longer delay overflows the browser's timer and fires immediately.
				timer = setTimeout(releaseAtDeadline, Math.min(remaining, 2_147_483_647));
				return;
			}
			if (progress.phase === "scheduled" || progress === elapsedAtMount) {
				void refreshAtDeadline();
			} else {
				finishBackoff(elapsed);
			}
		};
		releaseAtDeadline();
		return () => {
			lifetime.abort();
			stopWatching?.();
			clearTimeout(timer);
		};
	}, [elapsedAtMount, pending, progress, progressKey, queryClient, readKey, refetch, unavailable]);

	const readFailure = pairing.failureReason ?? pairing.error ?? (waiting ? progress.error : null);
	const readError = readFailure instanceof PairingRequestError ? readFailure : undefined;
	const rateLimit = progress?.kind === "backoff" ? progress : undefined;

	let state: PairingApprovalState;
	if (outcome !== undefined) {
		state = outcome;
	} else if (pairing.data?.step === "unavailable") {
		state = pairing.data;
	} else if (
		pairing.data !== undefined &&
		!(readFailure instanceof SyntaxError) &&
		(!pairing.isError || problemIsRetryable(readFailure))
	) {
		const { clientKind } = pairing.data.request;
		const answerError =
			answer.error instanceof PairingRequestError && answer.error.retryAt !== undefined
				? null
				: answer.error;
		const refusal = waiting
			? progress.error
			: (answerError ??
				(readError?.status === 429 && readError.retryAt === undefined ? readError : null));
		const send = (choice: Answer) => {
			if (canRead() && queryClient.isMutating({ mutationKey: answerKey, exact: true }) === 0) {
				answer.mutate(choice);
			}
		};
		state = {
			step: "request",
			request: pairing.data.request,
			pending,
			answerDisabled:
				pendingAnswer === "other" || waiting || (rateLimit !== undefined && pairing.isFetching),
			refusal: refusalOf(refusal),
			onApprove: (userCode) => send({ kind: "approve", userCode, clientKind }),
			onRefuse: () => send({ kind: "refuse", clientKind }),
		};
	} else if (readFailure === null) {
		state = { step: "loading" };
	} else {
		state = {
			step: "error",
			error: readError?.cause ?? readFailure,
			retryAt: rateLimit?.retryAt,
			retryDisabled: waiting,
			pending: !waiting && pairing.isFetching,
			onRetry: () => {
				if (canRead()) {
					void refetch({ cancelRefetch: false });
				}
			},
		};
	}
	return (
		<PairingApprovalPage
			key={selection}
			state={state}
			account={outcome === undefined ? accountView : undefined}
		/>
	);
}
