import type { IdentityProviderView } from "@/api/types.gen";

export function hasRegistrationId(value: IdentityProviderView["registrationId"]): value is string {
	return typeof value === "string" && value.trim() !== "";
}

/** Only an explicit sign-in registration can start an OAuth redirect. */
export function isSignInProvider(provider: IdentityProviderView): boolean {
	return provider.use === "SIGN_IN" && hasRegistrationId(provider.registrationId);
}
