import type { LoginSettings } from "@/domain/integrations/login";
import { openIdScopes } from "@/domain/integrations/openid-scopes";

export const login = {
	type: "OIDC",
	name: "Single sign-on",
	choice: { order: 2, label: "OpenID Connect (single sign-on)" },
	instance: { address: "issuer", example: "https://login.example.org/realms/example" },
	scopes: openIdScopes,
} satisfies LoginSettings;
