import { projectHost } from "@/domain/integrations/tool-navigation";
import { AccountRef } from "@/domain/items/AccountRef";

export function contributorLogin(login: string) {
	return <AccountRef provider={projectHost.provider} name={`@${login}`} />;
}
