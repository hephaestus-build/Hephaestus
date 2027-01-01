import type { SiteReader } from "@/areas/operations/installation/site/OperatorText";
import { useAuth } from "@/runtime/auth/AuthContext";

/** Who reads a page that anybody can open. */
export function useSiteReader(): SiteReader {
	const { isAuthenticated, isAppAdmin } = useAuth();
	if (!isAuthenticated) {
		return "signed-out";
	}
	return isAppAdmin ? "instance-admin" : "member";
}
