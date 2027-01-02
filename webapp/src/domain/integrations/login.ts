import type { LoginSettings } from "@/domain/accounts/login";

/** Sign-in registrations are independent of the tools a workspace connects. */
export const loginDeclarations = Object.values(
	import.meta.glob<LoginSettings>("../../integrations/*/login.ts", {
		eager: true,
		import: "login",
	}),
);
