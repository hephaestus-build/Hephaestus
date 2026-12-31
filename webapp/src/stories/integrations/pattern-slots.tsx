import { AccountRef } from "@/integrations/items/AccountRef";
import { projectHost } from "@/runtime/tool-navigation";

export function contributorLogin(login: string) {
	return <AccountRef provider={projectHost.provider} name={`@${login}`} />;
}
