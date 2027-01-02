import { loginProvider } from "@/domain/accounts/login";
import { hasText } from "@/lib/text";
import { useConnectedAccounts } from "@/modules/accounts/privacy/use-connected-accounts";

/** Whether the person connected Slack, and the sign-in provider that connects it on this server. */
export function useSlackAccount() {
	const { linkedIdentitiesQuery, identityProvidersQuery } = useConnectedAccounts();
	return {
		loading: linkedIdentitiesQuery.isPending || identityProvidersQuery.isPending,
		linked:
			linkedIdentitiesQuery.data?.some(
				({ providerType }) => loginProvider(providerType).slackSettings,
			) === true,
		registrationId: identityProvidersQuery.data?.find(
			({ providerType, registrationId }) =>
				loginProvider(providerType).slackSettings && hasText(registrationId),
		)?.registrationId,
	};
}
