import type { LoginSettings } from "@/domain/accounts/login";
import { openIdScopes } from "@/domain/integrations/openid-scopes";

export const login = {
	type: "OIDC",
	name: "Single sign-on",
	choice: { order: 2, label: "OpenID Connect (single sign-on)", firstAdministrator: true },
	instance: { address: "issuer", example: "https://login.example.org/realms/example" },
	setup: `Register a confidential client. Use the authorization code flow with PKCE (S256), the scopes ${openIdScopes}, and this redirect URI.`,
	scopes: openIdScopes,
} satisfies LoginSettings;
