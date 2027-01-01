import { signInChoice } from "@/domain/integrations/login";
import { useRecentSignIn } from "@/runtime/auth/use-recent-sign-in";

export function useConfirmAccess(enabled: boolean, returnTo?: string) {
	return useRecentSignIn(enabled, signInChoice, returnTo);
}
