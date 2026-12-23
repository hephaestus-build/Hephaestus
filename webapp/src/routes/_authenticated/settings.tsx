import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	createFileRoute,
	retainSearchParams,
	useLocation,
	useNavigate,
} from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { useAccountDangerZone } from "@/areas/accounts/hooks/use-account-danger-zone";
import { useBrowserAssistantSetting } from "@/areas/accounts/hooks/use-browser-assistant-setting";
import { useLeaveWorkspace } from "@/areas/accounts/hooks/use-leave-workspace";
import { useOperatorStatement } from "@/areas/accounts/hooks/use-operator-statement";
import { useOwnSupportShares } from "@/areas/accounts/hooks/use-own-support-shares";
import { usePasskeySettings } from "@/areas/accounts/hooks/use-passkey-settings";
import { usePersonalAiScope } from "@/areas/accounts/hooks/use-personal-ai-scope";
import { combineReadFailures, readRetry } from "@/components/common/panel-state";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { toast } from "@/lib/toast";
import type { Route as RootRoute } from "@/routes/__root";

import {
	getAccountAiChoiceOptions,
	getPersonalAiReadinessQueryKey,
	getAccountAiChoiceQueryKey,
	getConsentStatusOptions,
	getConsentStatusQueryKey,
	getCurrentUserQueryKey,
	getNotificationPreferencesOptions,
	getProductFeedbackSharingOptions,
	getProductFeedbackSharingQueryKey,
	getPublicActivityChoiceOptions,
	getPublicActivityChoiceQueryKey,
	getNotificationPreferencesQueryKey,
	getSlackUserPreferencesOptions,
	getSlackUserPreferencesQueryKey,
	getUserSettingsOptions,
	getUserSettingsQueryKey,
	listIdentityProvidersOptions,
	listLinkedIdentitiesQueryKey,
	listSessionsOptions,
	listSessionsQueryKey,
	revokeOtherSessionsMutation,
	revokeSessionMutation,
	unlinkIdentityMutation,
	updateAccountAiChoiceMutation,
	updatePublicActivityChoiceMutation,
	updateResearchConsentMutation,
	updateNotificationPreferencesMutation,
	updateProductFeedbackSharingMutation,
	updateSlackUserPreferencesMutation,
	updateUserSettingsMutation,
	grantSlackPersonalContextMutation,
	revokeSlackPersonalContextMutation,
} from "@/api/@tanstack/react-query.gen";
import { listLinkedIdentities } from "@/api/sdk.gen";
import type {
	SessionView,
	SlackUserPreferences,
	WorkspaceSlackPreferences,
	UpdateNotificationPreferences,
	UpdateUserSettings,
	UserSettings,
} from "@/api/types.gen";
import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { WORDING_VERSION } from "@/areas/accounts/auth/consent-wording";
import type { EmailPreferencesSectionProps } from "@/areas/accounts/settings/EmailPreferencesSection";
import type { LinkedAccountsSectionProps } from "@/areas/accounts/settings/LinkedAccountsSection";
import { PasskeySettings } from "@/areas/accounts/settings/PasskeySettings";
import type { ProductFeedbackSharingSectionProps } from "@/areas/accounts/settings/ProductFeedbackSharingSection";
import type { PublicActivitySectionProps } from "@/areas/accounts/settings/PublicActivitySection";
import type { SessionsSectionProps } from "@/areas/accounts/settings/SessionsSection";
import { SettingsPage } from "@/areas/accounts/settings/SettingsPage";
import type { SlackPersonalContextProblem } from "@/areas/accounts/settings/SlackPersonalContextField";
import type { SlackPreferencesSectionProps } from "@/areas/accounts/settings/SlackPreferencesSection";
import type { TimeZoneSectionProps } from "@/areas/accounts/settings/TimeZoneSection";
import { memberOnboardingQueryScope } from "@/areas/workspaces/hooks/use-member-onboarding";
import { announcePublicActivityChoice } from "@/areas/workspaces/lib/public-activity-choice";
import { HOME_BACK_PARENT, PageBack } from "@/components/layout/PageBack";
import { filedUnder, pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { browserTimeZone, TIME_ZONES } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import {
	isProblemType,
	problemDetailOf,
	problemIsRetryable,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";
import { rememberConsent } from "@/runtime/auth/guard";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { refreshPublicActivity } from "@/runtime/tanstack-query/refresh-public-activity";

/** Every Slack preference write, whichever workspace it changes. */
const SLACK_PREFERENCE_WRITE_KEY = ["updateSlackUserPreferences"];
/** Every personal-context grant or revocation, whichever workspace it changes. */
const SLACK_CONTEXT_WRITE_KEY = ["slackPersonalContext"];

/**
 * The Slack preferences with one workspace's row changed. A write puts in only the choice it saved: its
 * answer can be older than the row's other choice, and only a read supplies the revision.
 */
function withSlackChange(
	current: SlackUserPreferences,
	workspaceSlug: string,
	change: Partial<WorkspaceSlackPreferences>,
): SlackUserPreferences {
	return {
		workspaces: current.workspaces.map((workspace) =>
			workspace.workspaceSlug === workspaceSlug ? { ...workspace, ...change } : workspace,
		),
	};
}

/** Without its revision, no choice of a workspace can be turned on until a read supplies the next one. */
const NO_SLACK_REVISION = { bindingRevision: undefined };

/** The Slack preferences after a withdrawn grant, which the server answers with no body. */
function withoutSlackGrant(
	current: SlackUserPreferences,
	workspaceSlug: string,
): SlackUserPreferences {
	const { workspaces } = withSlackChange(current, workspaceSlug, NO_SLACK_REVISION);
	return {
		workspaces: workspaces.map((workspace) =>
			workspace.workspaceSlug === workspaceSlug
				? {
						...workspace,
						personalContext: {
							granted: false,
							termsVersion: workspace.personalContext.termsVersion,
						},
					}
				: workspace,
		),
	};
}

/** Why a personal-context change did not apply, as the field shows it. */
function slackContextProblemOf(error: unknown): SlackPersonalContextProblem {
	const status = problemStatusOf(error);
	if (status === 404) {
		return { kind: "notConnected" };
	}
	return { kind: "failed", error };
}
const SESSION_REVOKE_KEY = ["revokeSession"];

function slackPreferenceWorkspaceOf(variables: unknown): string | undefined {
	return pathString(variables, "workspaceSlug");
}

export const Route = createFileRoute("/_authenticated/settings")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	head: pageHead("User settings"),
	component: RouteComponent,
});

function RouteComponent() {
	const passkeys = usePasskeySettings();
	const dangerZoneProps = useAccountDangerZone({ onAccountDeleted: openSignInAfterDeletion });
	const supportSharesProps = useOwnSupportShares();
	const operatorStatementProps = useOperatorStatement();
	const leaveWorkspaceProps = useLeaveWorkspace();
	const queryClient = useQueryClient();
	const { linkAccount, isAppAdmin, linkedProviders } = useAuth();
	const userSettingsQueryKey = getUserSettingsQueryKey();
	const consentQuery = useQuery(getConsentStatusOptions({}));
	const accountConsent = consentQuery.data;
	const consentRetry = readRetry(consentQuery);
	const navigate = useNavigate();
	const location = useLocation();

	// Setup can fall due again while this page is open — a renamed research organisation asks its
	// question afresh. The parent guard only runs on navigation, so without this the reader is left on
	// a page whose controls have quietly gone and whose writes the server has started refusing.
	useEffect(() => {
		if (accountConsent?.completed === false && location.pathname === Route.fullPath) {
			void navigate({ to: "/consent", search: { returnTo: location.href }, replace: true });
		}
	}, [accountConsent?.completed, location.href, location.pathname, navigate]);

	const {
		data: settings,
		isLoading,
		isError: settingsError,
		refetch: refetchSettings,
	} = useQuery({
		...getUserSettingsOptions({}),
		retry: (failureCount, error) => failureCount < 1 && retryQuery(failureCount, error),
	});

	const preferencesQuery = useQuery(getNotificationPreferencesOptions());
	const preferencesMutation = useMutation({
		...updateNotificationPreferencesMutation(),
		onMutate: async () => {
			await queryClient.cancelQueries({ queryKey: getNotificationPreferencesQueryKey() });
		},
		onSuccess: async (preferences) => {
			await queryClient.cancelQueries({ queryKey: getNotificationPreferencesQueryKey() });
			queryClient.setQueryData(getNotificationPreferencesQueryKey(), preferences);
		},
		onError: async (error) => {
			await queryClient.invalidateQueries({ queryKey: getNotificationPreferencesQueryKey() });
			toast.error(
				problemStatusOf(error) === 412
					? "Your choices changed elsewhere. Review the updated choices and try again."
					: problemDetailOf(error, "We could not update your choices. Try again."),
			);
		},
	});
	// The one writer of the notification preferences: the email choices share one ETag, so a second
	// writer would send a stale one.
	const updatePreferences = (patch: Partial<UpdateNotificationPreferences>) => {
		const current = preferencesQuery.data;
		if (current === undefined || preferencesMutation.isPending) {
			return;
		}
		const { productFeedback, productFeedbackUpdates, workspaceAlerts } = current;
		preferencesMutation.mutate({
			headers: { "If-Match": current.etag },
			body: {
				productFeedback,
				productFeedbackUpdates,
				workspaceAlerts,
				...patch,
			},
		});
	};
	const preferences = preferencesQuery.data;
	let emailPreferencesState: EmailPreferencesSectionProps["state"] = { status: "loading" };
	if (preferencesQuery.isError) {
		emailPreferencesState = {
			status: "error",
			error: preferencesQuery.error,
			...readRetry(preferencesQuery),
		};
	} else if (preferences !== undefined) {
		emailPreferencesState = {
			status: "ready",
			preferences,
			pending: preferencesMutation.isPending,
			onChange: updatePreferences,
		};
	}
	const emailPreferencesProps: EmailPreferencesSectionProps = {
		isAppAdmin,
		state: emailPreferencesState,
	};

	const linkedIdentitiesQuery = useQuery({
		queryKey: listLinkedIdentitiesQueryKey({}),
		queryFn: async ({ signal }) => {
			const { data } = await listLinkedIdentities({ signal, throwOnError: true });
			// Consume the confirmation before TanStack Query caches the identities.
			return data.map(({ linkConfirmation, ...identity }) => {
				if (hasText(linkConfirmation)) {
					toast.success(`Connected ${linkConfirmation}`);
				}
				return identity;
			});
		},
	});

	const identityProvidersQuery = useQuery({
		...listIdentityProvidersOptions({}),
	});

	const updateSettingsMutation = useMutation({
		...updateUserSettingsMutation(),
		onMutate: async () => {
			await queryClient.cancelQueries({
				queryKey: userSettingsQueryKey,
			});
		},
		onError: () => {
			toast.error("We could not update your settings. Try again.");
		},
		onSuccess: (data) => {
			queryClient.setQueryData(userSettingsQueryKey, data);
		},
		onSettled: () => {
			void queryClient.invalidateQueries({
				queryKey: userSettingsQueryKey,
			});
		},
	});

	// Reads the latest cache to avoid a stale-closure race under rapid toggling. The time zone is sent
	// only when it changes, because the server keeps the saved one when the request has none.
	const updateSetting = (
		patch: Partial<UpdateUserSettings>,
		options?: { onSuccess: () => void },
	) => {
		const current = queryClient.getQueryData<UserSettings>(userSettingsQueryKey);
		if (!current || updateSettingsMutation.isPending) {
			return;
		}
		updateSettingsMutation.mutate(
			{
				body: {
					practiceFeedbackDeliveryEnabled: current.practiceFeedbackDeliveryEnabled,
					...patch,
				},
			},
			options,
		);
	};

	const handlePracticeFeedbackToggle = (checked: boolean) =>
		updateSetting({ practiceFeedbackDeliveryEnabled: checked });

	const researchConsentMutation = useMutation({
		...updateResearchConsentMutation(),
		onSuccess: (status) => {
			rememberConsent(queryClient, status);
		},
		onError: (error) => {
			// The refusal may be the notice moving on — a renamed research organisation, or setup owed
			// again. Re-read it so the control reflects what this instance is now asking.
			void queryClient.invalidateQueries({ queryKey: getConsentStatusQueryKey({}) });
			// A retry cannot succeed while this page still shows words the server has replaced.
			toast.error(
				problemStatusOf(error) === 409
					? "Hephaestus was updated while this page was open. Reload the page, then try again."
					: "We could not update your research participation. Try again.",
			);
		},
	});

	// Echo the wording and organisation this page rendered: a settings tab left open across a new
	// release or a change of research organisation would otherwise record a decision about words the
	// reader never saw. The server refuses the mismatch.
	const handleResearchToggle = (checked: boolean) =>
		researchConsentMutation.mutate({
			body: {
				granted: checked,
				noticeVersion: WORDING_VERSION,
				researchOrganization: accountConsent?.researchOrganization,
			},
		});

	const aiChoiceQuery = useQuery(getAccountAiChoiceOptions({}));
	const aiChoiceRetry = readRetry(aiChoiceQuery);
	const rereadAiChoiceUses = () => {
		// Every workspace's setup page reads the same answer.
		void queryClient.invalidateQueries({ queryKey: memberOnboardingQueryScope() });
		// The choice decides whether Hephaestus can answer outside a workspace.
		void queryClient.invalidateQueries({ queryKey: getPersonalAiReadinessQueryKey({}) });
	};
	const aiChoiceMutation = useMutation({
		...updateAccountAiChoiceMutation(),
		onSuccess: (data) => {
			queryClient.setQueryData(getAccountAiChoiceQueryKey({}), data);
			rereadAiChoiceUses();
		},
		onError: (error) => {
			// The choice is saved and only its recovery record waits, so the page shows it as saved.
			if (isProblemType(error, "journal-pending")) {
				void queryClient.invalidateQueries({ queryKey: getAccountAiChoiceQueryKey({}) });
				rereadAiChoiceUses();
				return;
			}
			toast.error("We could not save your AI choice. Try again.");
		},
	});

	const personalAiScope = usePersonalAiScope(aiChoiceQuery.data);

	const browserAssistantProps = useBrowserAssistantSetting(aiChoiceQuery.data);

	const publicActivityQuery = useQuery(getPublicActivityChoiceOptions({}));
	const publicActivityMutation = useMutation({
		...updatePublicActivityChoiceMutation(),
		onSuccess: (data) => {
			queryClient.setQueryData(getPublicActivityChoiceQueryKey({}), data);
			void refreshPublicActivity(queryClient);
			announcePublicActivityChoice(data.visible);
		},
		onError: () => {
			toast.error("We could not save your choice. Try again.");
		},
		onSettled: () => {
			void queryClient.invalidateQueries({ queryKey: getPublicActivityChoiceQueryKey({}) });
		},
	});

	let publicActivityState: PublicActivitySectionProps["state"] = { status: "loading" };
	if (publicActivityQuery.isError) {
		publicActivityState = {
			status: "error",
			error: publicActivityQuery.error,
			...readRetry(publicActivityQuery),
		};
	} else if (publicActivityQuery.data !== undefined) {
		publicActivityState = {
			status: "ready",
			visible: publicActivityQuery.data.visible,
			pending: publicActivityMutation.isPending,
			onVisibleChange: (visible) => publicActivityMutation.mutate({ body: { visible } }),
		};
	}

	const sharingQuery = useQuery(getProductFeedbackSharingOptions());
	const sharingMutation = useMutation({
		...updateProductFeedbackSharingMutation(),
		onSuccess: (data) => {
			queryClient.setQueryData(getProductFeedbackSharingQueryKey(), data);
		},
		onError: () => {
			toast.error("We could not save your choice. Try again.");
			void queryClient.invalidateQueries({ queryKey: getProductFeedbackSharingQueryKey() });
		},
	});
	let productFeedbackSharingState: ProductFeedbackSharingSectionProps["state"] = {
		status: "loading",
	};
	if (sharingQuery.isError) {
		productFeedbackSharingState = {
			status: "error",
			error: sharingQuery.error,
			...readRetry(sharingQuery),
		};
	} else if (sharingQuery.data !== undefined) {
		productFeedbackSharingState = {
			status: "ready",
			sharing: sharingQuery.data,
			pending: sharingMutation.isPending,
			onChange: (body) => sharingMutation.mutate({ body }),
		};
	}

	// Disconnect a federated identity. The server enforces the lockout guard (409 on the last
	// identity) and ownership; the UI also disables that case. It also asks for a recent sign-in.
	const [disconnectChallenge, setDisconnectChallenge] = useState<StepUpChallenge | undefined>(
		undefined,
	);
	const unlinkMutation = useMutation({
		...unlinkIdentityMutation(),
		onSuccess: () => {
			void queryClient.invalidateQueries({ queryKey: listLinkedIdentitiesQueryKey({}) });
			// The primary identity (avatar, username) the app shows may have been the one removed.
			void queryClient.invalidateQueries({ queryKey: getCurrentUserQueryKey() });
			toast.success("Account disconnected");
		},
		onError: (error) => {
			const challenge = stepUpChallengeOf(error);
			if (challenge) {
				setDisconnectChallenge(challenge);
				return;
			}
			toast.error(problemDetailOf(error, "We could not disconnect that account. Try again."));
		},
	});

	const slackPreferencesQueryKey = getSlackUserPreferencesQueryKey({});
	const [changedSlackWorkspaces, setChangedSlackWorkspaces] = useState<ReadonlySet<string>>(
		new Set(),
	);
	const markSlackConflict = (slug: string, changed: boolean) => {
		setChangedSlackWorkspaces((current) => {
			const next = new Set(current);
			if (changed) {
				next.add(slug);
			} else {
				next.delete(slug);
			}
			return next;
		});
	};
	const refreshSlackPreferences = async () =>
		queryClient.invalidateQueries({ queryKey: slackPreferencesQueryKey });
	const reloadAfterSlackConflict = async (slug: string) => {
		// Before the read, and in the cache: neither of the workspace's choices can send the rejected
		// revision again, and a write to another workspace cannot bring it back.
		queryClient.setQueryData<SlackUserPreferences>(
			slackPreferencesQueryKey,
			(current) => current && withSlackChange(current, slug, NO_SLACK_REVISION),
		);
		markSlackConflict(slug, true);
		await refreshSlackPreferences();
	};
	const updateSlackPreferencesMutation = useMutation({
		...filedUnder(SLACK_PREFERENCE_WRITE_KEY, updateSlackUserPreferencesMutation()),
		retry: false,
		onMutate: ({ path }) => markSlackConflict(path.workspaceSlug, false),
		onSuccess: ({ channelMessagesAllowed }, { path }) => {
			queryClient.setQueryData<SlackUserPreferences>(
				slackPreferencesQueryKey,
				(current) =>
					current && withSlackChange(current, path.workspaceSlug, { channelMessagesAllowed }),
			);
			toast.success(
				channelMessagesAllowed === true
					? "Slack channel-message use is on."
					: "Slack channel-message use is off.",
			);
			// Not awaited: the write is over, so the person can already take the choice back.
			void refreshSlackPreferences();
		},
		onError: async (error, { path, body }) => {
			if (problemStatusOf(error) === 409 && body.channelMessagesAllowed) {
				await reloadAfterSlackConflict(path.workspaceSlug);
				return;
			}
			toast.error(problemDetailOf(error, "We could not update your Slack preferences. Try again."));
			if (problemStatusOf(error) === 404 || problemStatusOf(error) === 409) {
				await refreshSlackPreferences();
			}
		},
	});
	const updatingSlackWorkspaceSlugs = usePendingMutationIds(
		SLACK_PREFERENCE_WRITE_KEY,
		slackPreferenceWorkspaceOf,
	);

	const accountsFailure = combineReadFailures([linkedIdentitiesQuery, identityProvidersQuery]);
	const [slackContextProblems, setSlackContextProblems] = useState<
		ReadonlyMap<string, SlackPersonalContextProblem>
	>(new Map());
	const settleSlackContext = (workspaceSlug: string, problem?: SlackPersonalContextProblem) => {
		setSlackContextProblems((current) => {
			const next = new Map(current);
			if (problem === undefined) {
				next.delete(workspaceSlug);
			} else {
				next.set(workspaceSlug, problem);
			}
			return next;
		});
	};
	const slackContextFailed = async (workspaceSlug: string, error: unknown) => {
		if (problemStatusOf(error) === 409) {
			// A conflict can mean new terms or a different Slack connection. Only the read can tell.
			await reloadAfterSlackConflict(workspaceSlug);
			return;
		}
		settleSlackContext(workspaceSlug, slackContextProblemOf(error));
		if (problemStatusOf(error) === 404) {
			await refreshSlackPreferences();
		}
	};
	const grantSlackContextMutation = useMutation({
		...filedUnder(SLACK_CONTEXT_WRITE_KEY, grantSlackPersonalContextMutation()),
		retry: false,
		onMutate: ({ path }) => {
			markSlackConflict(path.workspaceSlug, false);
			settleSlackContext(path.workspaceSlug);
		},
		onSuccess: ({ personalContext }, { path }) => {
			queryClient.setQueryData<SlackUserPreferences>(
				slackPreferencesQueryKey,
				(current) => current && withSlackChange(current, path.workspaceSlug, { personalContext }),
			);
			// Not awaited: the write is over, so the person can already withdraw the grant.
			void refreshSlackPreferences();
		},
		onError: async (error, { path }) => slackContextFailed(path.workspaceSlug, error),
	});
	const revokeSlackContextMutation = useMutation({
		...filedUnder(SLACK_CONTEXT_WRITE_KEY, revokeSlackPersonalContextMutation()),
		retry: false,
		onMutate: ({ path }) => {
			markSlackConflict(path.workspaceSlug, false);
			settleSlackContext(path.workspaceSlug);
		},
		// The grant is gone, whatever the read after it does. Turning it on again waits for that read.
		onSuccess: async (_answer, { path }) => {
			queryClient.setQueryData<SlackUserPreferences>(
				slackPreferencesQueryKey,
				(current) => current && withoutSlackGrant(current, path.workspaceSlug),
			);
			await refreshSlackPreferences();
		},
		onError: async (error, { path }) => slackContextFailed(path.workspaceSlug, error),
	});
	const slackContextPendingSlugs = usePendingMutationIds(
		SLACK_CONTEXT_WRITE_KEY,
		slackPreferenceWorkspaceOf,
	);
	const slackContextWriting = (workspaceSlug: string) =>
		queryClient.isMutating({
			mutationKey: SLACK_CONTEXT_WRITE_KEY,
			predicate: ({ state }) => slackPreferenceWorkspaceOf(state.variables) === workspaceSlug,
		}) > 0;

	const linkedAccountsProps: LinkedAccountsSectionProps = {
		identities: linkedIdentitiesQuery.data ?? [],
		providers: identityProvidersQuery.data ?? [],
		linkedProviders,
		onLink: (registrationId) => linkAccount(registrationId, location.href),
		// Guard against a double-submit: the trigger uses aria-disabled (kept focusable for the
		// busy announcement), which does not block clicks, so a mid-flight re-confirm would fire a
		// second DELETE against the already-removed row.
		onUnlink: (id) => {
			if (!unlinkMutation.isPending) {
				unlinkMutation.mutate({ path: { id } });
			}
		},
		unlinkingId: unlinkMutation.isPending ? unlinkMutation.variables.path.id : null,
		loading: linkedIdentitiesQuery.isLoading || identityProvidersQuery.isLoading,
		isError: accountsFailure !== undefined,
		pending: false,
		...accountsFailure,
	};

	const slackProvider = identityProvidersQuery.data?.find(
		(provider) => provider.providerType?.toUpperCase() === "SLACK",
	);
	const slackIdentity = linkedIdentitiesQuery.data?.find(
		(identity) => identity.providerType.toUpperCase() === "SLACK",
	);
	const slackAvailable = hasText(slackProvider?.registrationId) || slackIdentity !== undefined;

	const slackPreferencesQuery = useQuery({
		...getSlackUserPreferencesOptions({}),
		enabled: slackAvailable,
		retry: (failureCount, error) => failureCount < 1 && retryQuery(failureCount, error),
	});

	const slackPreferencesProps: SlackPreferencesSectionProps = {
		workspaces:
			slackPreferencesQuery.isError && !problemIsRetryable(slackPreferencesQuery.error)
				? []
				: (slackPreferencesQuery.data?.workspaces ?? []),
		changedWorkspaceSlugs: changedSlackWorkspaces,
		isSlackLinked: Boolean(slackIdentity),
		canConnectSlack: Boolean(slackProvider?.registrationId),
		onConnectSlack: () => {
			if (hasText(slackProvider?.registrationId)) {
				linkAccount(slackProvider.registrationId, location.href);
			}
		},
		// One write per workspace at a time; another workspace's write never holds this one up.
		onToggleChannelMessages: (workspaceSlug, channelMessagesAllowed, bindingRevision) => {
			if (channelMessagesAllowed && !hasText(bindingRevision)) {
				return;
			}
			const writing = queryClient.isMutating({
				mutationKey: SLACK_PREFERENCE_WRITE_KEY,
				predicate: ({ state }) => slackPreferenceWorkspaceOf(state.variables) === workspaceSlug,
			});
			if (writing === 0) {
				updateSlackPreferencesMutation.mutate({
					path: { workspaceSlug },
					body: channelMessagesAllowed
						? { channelMessagesAllowed, bindingRevision }
						: { channelMessagesAllowed },
				});
			}
		},
		updatingWorkspaceSlugs: updatingSlackWorkspaceSlugs,
		// One personal-context change per workspace at a time.
		onGrantPersonalContext: (workspaceSlug, termsVersion, bindingRevision) => {
			if (hasText(bindingRevision) && !slackContextWriting(workspaceSlug)) {
				grantSlackContextMutation.mutate({
					path: { workspaceSlug },
					body: { termsVersion, bindingRevision },
				});
			}
		},
		onRevokePersonalContext: (workspaceSlug) => {
			if (!slackContextWriting(workspaceSlug)) {
				revokeSlackContextMutation.mutate({ path: { workspaceSlug } });
			}
		},
		personalContextPendingSlugs: slackContextPendingSlugs,
		personalContextProblems: slackContextProblems,
		loading:
			linkedIdentitiesQuery.isLoading ||
			identityProvidersQuery.isLoading ||
			(slackAvailable && slackPreferencesQuery.isLoading),
		isError: slackAvailable && slackPreferencesQuery.isError,
		error: slackPreferencesQuery.error,
		pending: slackPreferencesQuery.isFetching,
		onRetry: () => {
			void slackPreferencesQuery.refetch({ cancelRefetch: false });
		},
	};

	const sessionsQuery = useQuery(listSessionsOptions({}));
	// Read the list again after every answer: a session can end even when its sign-out fails.
	const rereadSessionsAfterSignOut = async () =>
		queryClient.invalidateQueries({ queryKey: listSessionsQueryKey() });
	const [signOutChallenge, setSignOutChallenge] = useState<StepUpChallenge | undefined>(undefined);
	// An ended session leaves the list at once, so a failed reread cannot show it again.
	const keepSessions = (kept: (session: SessionView) => boolean) =>
		queryClient.setQueryData<SessionView[]>(listSessionsQueryKey(), (shown) => shown?.filter(kept));
	const revokeSession = useMutation({
		...filedUnder(SESSION_REVOKE_KEY, revokeSessionMutation()),
		onSuccess: (_answer, { path: { sessionId } }) => {
			keepSessions((session) => session.sessionId !== sessionId);
			toast.success("Signed out of that session");
		},
		onError: (error) => {
			const challenge = stepUpChallengeOf(error);
			if (challenge) {
				setSignOutChallenge(challenge);
				return;
			}
			toast.error("We could not sign out that session. Try again.");
		},
		onSettled: rereadSessionsAfterSignOut,
	});
	// Every revoke in flight, not only the latest: each row stays held until its own answer.
	const revokingSessionIds = usePendingMutationIds(SESSION_REVOKE_KEY, (variables) =>
		pathString(variables, "sessionId"),
	);
	const revokeOtherSessions = useMutation({
		...revokeOtherSessionsMutation(),
		onSuccess: () => {
			keepSessions((session) => session.current);
			toast.success("Signed out of all other sessions");
		},
		onError: (error) => {
			const challenge = stepUpChallengeOf(error);
			if (challenge) {
				setSignOutChallenge(challenge);
				return;
			}
			toast.error("We could not sign out your other sessions. Try again.");
		},
		onSettled: rereadSessionsAfterSignOut,
	});
	const sessionsRetry = readRetry(sessionsQuery);
	// The last list that loaded stays when a later read fails, with that failure and a retry above it.
	let sessionsState: SessionsSectionProps["state"] = { status: "loading" };
	if (sessionsQuery.data !== undefined) {
		sessionsState = {
			status: "ready",
			sessions: sessionsQuery.data,
			revokingSessionIds,
			revokingOthers: revokeOtherSessions.isPending,
			onRevoke: (sessionId) => revokeSession.mutate({ path: { sessionId } }),
			onRevokeOthers: () => revokeOtherSessions.mutate({}),
			refreshError: sessionsQuery.isError
				? { error: sessionsQuery.error, ...sessionsRetry }
				: undefined,
		};
	} else if (sessionsQuery.isError) {
		sessionsState = { status: "error", error: sessionsQuery.error, ...sessionsRetry };
	}

	return (
		<>
			<SettingsPage
				back={<PageBack parent={HOME_BACK_PARENT} />}
				passkeys={<PasskeySettings {...passkeys} />}
				emailPreferencesProps={emailPreferencesProps}
				settingsError={settingsError}
				onRetrySettings={() => {
					void refetchSettings();
				}}
				practiceFeedbackProps={{
					practiceFeedbackDeliveryEnabled: settings?.practiceFeedbackDeliveryEnabled ?? true,
					onTogglePracticeFeedback: handlePracticeFeedbackToggle,
					loading: isLoading,
					pending: updateSettingsMutation.isPending,
				}}
				timeZoneProps={timeZoneSectionProps(settings, updateSettingsMutation, (timeZone) =>
					updateSetting({ timeZone }),
				)}
				// No configured organisation means no research on this deployment, and a switch for it
				// nobody runs is a promise the instance cannot keep.
				// Setup owns the question until it is answered for the organisation currently named; a switch
				// before that would stand in for a consent this account has not given. A failed read still
				// shows the section, because its Retry is the only way to find out whether there is one.
				showResearchSection={
					consentQuery.isError ||
					(accountConsent?.researchOrganization !== undefined && accountConsent.completed)
				}
				researchProps={{
					organization: accountConsent?.researchOrganization ?? "",
					participateInResearch: accountConsent?.participateInResearch ?? false,
					onToggleResearch: handleResearchToggle,
					loading: consentQuery.isLoading,
					pending: researchConsentMutation.isPending,
					isError: consentQuery.isError,
					error: consentQuery.error,
					onRetry: consentRetry.onRetry,
					retryPending: consentRetry.pending,
				}}
				aiChoiceProps={{
					choice: aiChoiceQuery.data?.choice ?? undefined,
					onSave: (choice) => aiChoiceMutation.mutate({ body: { choice } }),
					pending: aiChoiceMutation.isPending,
					loading: aiChoiceQuery.isLoading,
					isError: aiChoiceQuery.isError,
					error: aiChoiceQuery.error,
					onRetry: aiChoiceRetry.onRetry,
					retryPending: aiChoiceRetry.pending,
					personalUse: personalAiScope.control,
				}}
				browserAssistantProps={browserAssistantProps}
				publicActivityProps={{ state: publicActivityState }}
				productFeedbackSharingProps={{ state: productFeedbackSharingState }}
				linkedAccountsProps={linkedAccountsProps}
				showSlackPreferencesSection={slackAvailable}
				slackPreferencesProps={slackPreferencesProps}
				sessionsProps={{ state: sessionsState }}
				leaveWorkspaceProps={leaveWorkspaceProps}
				supportSharesProps={supportSharesProps}
				operatorStatementProps={operatorStatementProps}
				dangerZoneProps={dangerZoneProps}
			/>
			<RecentSignInConfirmAccess
				challenge={signOutChallenge}
				onClose={() => setSignOutChallenge(undefined)}
			/>
			<RecentSignInConfirmAccess
				challenge={disconnectChallenge}
				onClose={() => setDisconnectChallenge(undefined)}
			/>
			<RecentSignInConfirmAccess
				challenge={personalAiScope.challenge}
				onClose={personalAiScope.closeChallenge}
			/>
		</>
	);
}

/** The time zone section: the saved zone, or UTC with the browser's zone offered. Nothing is saved on load. */
function timeZoneSectionProps(
	settings: UserSettings | undefined,
	write: { isPending: boolean; isError: boolean; variables?: { body: UpdateUserSettings } },
	onChangeTimeZone: (timeZone: string) => void,
): TimeZoneSectionProps {
	const browserZone = browserTimeZone();
	return {
		...(hasText(settings?.timeZone) ? { timeZone: settings.timeZone } : {}),
		suggestedTimeZone: TIME_ZONES.includes(browserZone) ? browserZone : "UTC",
		zones: TIME_ZONES,
		loading: settings === undefined,
		pending: write.isPending,
		error: write.isError && write.variables?.body.timeZone !== undefined,
		onChangeTimeZone,
	};
}

/**
 * After deletion: a full reload to the sign-in page, which shows the notice that the Danger zone
 * recorded. No sign-out request: the deletion already revoked every session of the account.
 */
function openSignInAfterDeletion() {
	window.location.assign("/login");
}

/** Asks for a recent sign-in before a session is signed out or a sign-in method is disconnected. */
function RecentSignInConfirmAccess({
	challenge,
	onClose,
}: {
	challenge: StepUpChallenge | undefined;
	onClose: () => void;
}) {
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	return (
		<ConfirmAccessDialog
			open={challenge !== undefined}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
			maxAgeSeconds={challenge?.maxAgeSeconds}
			providers={confirmAccess.providers}
			loading={confirmAccess.loading}
			error={confirmAccess.error}
			onRetry={confirmAccess.retry}
			retrying={confirmAccess.retrying}
			onSignIn={confirmAccess.signIn}
		/>
	);
}
