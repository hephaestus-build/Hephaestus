import { noop, type QueryClient, queryOptions } from "@tanstack/react-query";

import {
	getConsentStatusQueryKey,
	getCurrentUserOptions,
	getMemberOnboardingOptions,
	getOwnMembershipOptions,
	listWorkspacesOptions,
} from "@/api/@tanstack/react-query.gen";
import { getCurrentUser } from "@/api/sdk.gen";
import type { ConsentStatus, CurrentUserView, WorkspaceMembership } from "@/api/types.gen";
import { isRecord } from "@/lib/is-record";
import { clearAccountDeletedNoticeUnlessFor } from "@/runtime/auth/account-deleted-notice";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";

/** How long the identity read waits for an answer before the server counts as unreachable. */
export const IDENTITY_READ_TIMEOUT_MS = 10_000;

/** Statuses that say the server could not answer now, not that it refused the request. */
function unreachableStatus(status: number): boolean {
	return status >= 500 || status === 408 || status === 429;
}

/**
 * Whether a failed read means that the server could not answer: no response, a timeout, a server
 * error or a rate limit. Any other 4xx is the server's answer, such as a refused session or no access,
 * and asking again does not change it. Reads both a generated client's error body and an error whose
 * cause is the response.
 */
export function serverUnreachable(error: unknown): boolean {
	if (error instanceof Error && error.cause instanceof Response) {
		return unreachableStatus(error.cause.status);
	}
	if (isRecord(error) && typeof error.status === "number") {
		return unreachableStatus(error.status);
	}
	return true;
}

// The app keeps one query client for the lifetime of the tab. A refetch can replace the cached
// identity, so keep the account that started the session outside that cache until navigation.
const tabAccounts = new WeakMap<QueryClient, number>();
const tabUnmounts = new WeakMap<QueryClient, () => void>();

export function registerTabUnmount(client: QueryClient, unmount: () => void) {
	tabUnmounts.set(client, unmount);
}

export function clearTabSession(client: QueryClient) {
	// A dirty form can cancel navigation. Unmount it and its unload guard before leaving the tab.
	const unmount = tabUnmounts.get(client);
	tabUnmounts.delete(client);
	unmount?.();
	client.clear();
}

export function bindTabAccount(client: QueryClient, id: number) {
	if (!tabAccounts.has(client)) {
		tabAccounts.set(client, id);
	}
}

export function currentUserQueryOptions() {
	return queryOptions({
		...getCurrentUserOptions(),
		retry: false,
		staleTime: QUERY_STALE_TIME_MS,
		// Route guards await this shared request even when AuthProvider has no mounted observer, so
		// it ignores observer unmounts and ends only at its own deadline, which reads as unreachable.
		queryFn: async ({ client }) => {
			const { data, error, response } = await getCurrentUser({
				signal: AbortSignal.timeout(IDENTITY_READ_TIMEOUT_MS),
			});
			if (data !== undefined && response?.ok === true) {
				const account = tabAccounts.get(client);
				if (account !== undefined && data.id !== account) {
					// Observers must never receive the next account alongside this tab's private data.
					clearTabSession(client);
					window.location.reload();
					throw new Error("The signed-in account changed.");
				}
				// Drop another account's deletion notice before any page can show it.
				clearAccountDeletedNoticeUnlessFor(String(data.id));
				return data;
			}
			// The generated client's error body need not contain the actual HTTP status.
			throw new Error("Could not verify your session.", { cause: response ?? error });
		},
	});
}

/** Use cached identity during revalidation; cold-load outages reach the router error surface. */
export async function resolveCurrentUser(
	queryClient: QueryClient,
): Promise<CurrentUserView | null> {
	const options = currentUserQueryOptions();
	try {
		const user = await queryClient.query({ ...options, staleTime: "static" });
		void queryClient.query(options).catch(() => {
			/* the background revalidation may fail; the cached identity stands */
		});
		return user;
	} catch (error) {
		// A refused session has no identity; a server that cannot answer reaches the error surface.
		if (!serverUnreachable(error)) {
			return null;
		}
		throw error;
	}
}

export function isAppAdmin(
	user: Partial<Pick<CurrentUserView, "appRole">> | null | undefined,
): boolean {
	return user?.appRole === "APP_ADMIN";
}

export function workspaceMembershipQueryOptions(workspaceSlug: string) {
	return {
		...getOwnMembershipOptions({ path: { workspaceSlug } }),
		staleTime: QUERY_STALE_TIME_MS,
		// Retrying a refusal would stall the redirect of everyone who is legitimately not a member.
		retry: (failureCount: number, error: unknown) => serverUnreachable(error) && failureCount < 2,
	};
}

/**
 * Revalidate stale membership before navigation. A refusal is no membership, so it grants no access;
 * a server that cannot answer reaches the router error surface instead of a verdict on the reader.
 */
export async function resolveWorkspaceMembership(
	queryClient: QueryClient,
	workspaceSlug: string,
): Promise<WorkspaceMembership | null> {
	try {
		return await queryClient.query(workspaceMembershipQueryOptions(workspaceSlug));
	} catch (error) {
		if (serverUnreachable(error)) {
			throw error;
		}
		return null;
	}
}

// A gate decides on one answer; a retry would only hold the navigation back.
export const workspaceListGateOptions = () => ({ ...listWorkspacesOptions(), retry: false });
export const memberOnboardingGateOptions = (workspaceSlug: string) => ({
	...getMemberOnboardingOptions({ path: { workspaceSlug } }),
	retry: false,
});

export function workspaceAdministrationPath(workspaceSlug: string, pathname: string): boolean {
	const base = `/w/${encodeURIComponent(workspaceSlug)}`;
	return ["admin", "integrations", "models", "settings"].some((section) => {
		const path = `${base}/${section}`;
		return pathname === path || pathname.startsWith(`${path}/`);
	});
}

/** Whether the workspace gate sends a member who has not finished setup to it. Owners must be able to repair setup. */
export function onboardingGateApplies(workspaceSlug: string, pathname: string): boolean {
	const base = `/w/${encodeURIComponent(workspaceSlug)}`;
	return pathname !== `${base}/onboarding` && !workspaceAdministrationPath(workspaceSlug, pathname);
}

async function startWorkspaceReads(
	queryClient: QueryClient,
	workspace: { slug: string; pathname: string } | undefined,
) {
	const listed = await queryClient.query(workspaceListGateOptions());
	const item =
		workspace === undefined
			? undefined
			: listed.find(({ workspaceSlug }) => workspaceSlug === workspace.slug);
	if (workspace === undefined || item === undefined) {
		return;
	}
	await Promise.all([
		queryClient.query(workspaceMembershipQueryOptions(workspace.slug)),
		// A suspended workspace has no setup to finish: its gate sends the admin to its settings.
		item.status === "ACTIVE" && onboardingGateApplies(workspace.slug, workspace.pathname)
			? queryClient.query(memberOnboardingGateOptions(workspace.slug))
			: undefined,
	]);
}

/**
 * Starts the reads that the workspace gates under `_authenticated` await, instead of one level at a
 * time: the router runs a route's `beforeLoad` only after its parent's has finished. Call it only once
 * the reader's consent is recorded, since no protected read leaves before then. A workspace's own reads
 * wait until the list names it, because the server answers them with a 401 for some readers who are not
 * members, and a 401 starts session recovery. The gate that awaits a read reports its failure, so a
 * failure here is dropped.
 */
export function startGateReads(
	queryClient: QueryClient,
	workspace: { slug: string; pathname: string } | undefined,
) {
	void startWorkspaceReads(queryClient, workspace).catch(noop);
}

/**
 * Check before gated queries: the server rejects them with 428 until consent is recorded. The identity
 * carries the reader's consent, so this sends no read of its own. A cached identity revalidates in the
 * background, so consent that an operator makes outstanding again (new wording, another research
 * programme) is seen one navigation late; the server's 428 still refuses the reads in between.
 */
export async function consentIsPending(queryClient: QueryClient): Promise<boolean> {
	const user = await resolveCurrentUser(queryClient);
	return user !== null && !user.consent.completed;
}

/** Records a consent answer where both the consent page and the gates read it. */
export function rememberConsent(queryClient: QueryClient, status: ConsentStatus) {
	queryClient.setQueryData(getConsentStatusQueryKey({}), status);
	queryClient.setQueryData(
		currentUserQueryOptions().queryKey,
		(user) => user && { ...user, consent: status },
	);
}
