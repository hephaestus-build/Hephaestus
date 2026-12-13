import { useQuery } from "@tanstack/react-query";
import { createContext, type ReactNode, useContext } from "react";

import { failedReadInFlight } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

import { authClient, toUserProfile, type UserProfile } from "./auth-client";
import {
	isAppAdmin as computeIsAppAdmin,
	currentUserQueryOptions,
	serverUnreachable,
} from "./guard";

import { hasText } from "@/lib/text";

export type { UserProfile } from "./auth-client";

export type Session = "loading" | "signed-in" | "signed-out" | "unavailable" | "unchecked";

export interface AuthContextType {
	isAuthenticated: boolean;
	isLoading: boolean;
	isError: boolean;
	/** Unchecked means the public page skips the identity read. Unavailable means the server could not answer. */
	session: Session;
	sessionRetryPending: boolean;
	/** Reads the identity again now, as when the reader asks to try again. */
	retrySession: () => void;
	username: string | undefined;
	userRoles: string[];
	isAppAdmin: boolean;
	userProfile: UserProfile | undefined;
	login: (idpHint?: string, returnTo?: string) => void;
	/** Mints an admin session for the `dev` provider, which the server offers outside production only. */
	devLogin: (username: string, returnTo?: string) => Promise<void>;
	linkAccount: (providerAlias: string, returnTo?: string) => void;
	logout: () => Promise<void>;
	hasRole: (role: string) => boolean;
	getUserId: () => string | undefined;
	getGitProviderId: () => string | undefined;
	getUserProfilePictureUrl: () => string;
	linkedProviders: { type: string; serverUrl?: string }[];
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

export function useAuth() {
	const context = useContext(AuthContext);
	if (!context) {
		throw new Error("useAuth must be used within an AuthProvider");
	}
	return context;
}

function login(idpHint?: string, returnTo?: string) {
	authClient.login(idpHint, returnTo);
}

async function devLogin(username: string, returnTo?: string) {
	return authClient.devLogin(username, true, returnTo);
}

function linkAccount(providerAlias: string, returnTo?: string) {
	const destination =
		returnTo ?? (typeof window === "undefined" ? undefined : window.location.pathname);
	authClient.linkAccount(providerAlias, destination);
}

async function logout() {
	try {
		await authClient.logout();
	} catch {
		toast.error("We could not confirm that you signed out. Try again.");
	}
}

const UNAVAILABLE_RETRY_FIRST_MS = 2000;
const UNAVAILABLE_RETRY_CAP_MS = 30_000;

interface AuthProviderProps {
	children: ReactNode;
	identifySession?: boolean;
}

export function AuthProvider({ children, identifySession = true }: AuthProviderProps) {
	const userQuery = useQuery({
		...currentUserQueryOptions(),
		enabled: identifySession,
		// Ask again while the server cannot answer, doubling the wait up to 30 seconds.
		refetchInterval: ({ state }) =>
			state.data === undefined && state.status === "error" && serverUnreachable(state.error)
				? Math.min(
						UNAVAILABLE_RETRY_FIRST_MS * 2 ** (state.errorUpdateCount - 1),
						UNAVAILABLE_RETRY_CAP_MS,
					)
				: false,
	});
	const user = userQuery.data ?? null;
	const isLoading = identifySession && userQuery.isPending;
	const isError = identifySession && userQuery.isError;
	const sessionRetryPending = identifySession && failedReadInFlight(userQuery);

	const userProfile = user ? toUserProfile(user) : undefined;

	const isAppAdmin = computeIsAppAdmin(user);

	const hasRole = (role: string) => (user?.roles ?? []).includes(role);

	const username = user?.username ?? undefined;

	const getUserId = () => (user?.id == null ? undefined : String(user.id));

	const getGitProviderId = () => user?.gitProviderId ?? undefined;

	const getUserProfilePictureUrl = () => {
		if (hasText(user?.avatarUrl)) {
			return user.avatarUrl;
		}
		if (user?.identityProvider === "GITHUB" && hasText(user.gitProviderId)) {
			return `https://avatars.githubusercontent.com/u/${user.gitProviderId}`;
		}
		return "";
	};

	let session: Session = identifySession ? "signed-out" : "unchecked";
	if (user !== null) {
		session = "signed-in";
	} else if (isError && serverUnreachable(userQuery.error)) {
		session = "unavailable";
	} else if (isLoading) {
		session = "loading";
	}

	const value: AuthContextType = {
		isAuthenticated: user !== null,
		isLoading,
		isError,
		session,
		sessionRetryPending,
		retrySession: () => {
			if (isError && !sessionRetryPending) {
				void userQuery.refetch({ cancelRefetch: false });
			}
		},
		username,
		userRoles: user?.roles ?? [],
		isAppAdmin,
		userProfile,
		login,
		devLogin,
		linkAccount,
		logout,
		hasRole,
		getUserId,
		getGitProviderId,
		getUserProfilePictureUrl,
		linkedProviders: userProfile?.linkedProviders ?? [],
	};

	return <AuthContext value={value}>{children}</AuthContext>;
}
