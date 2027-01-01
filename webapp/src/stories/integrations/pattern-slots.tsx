import { AccountRef } from "@/domain/items/AccountRef";
import { projectHost } from "@/domain/integrations/tool-navigation";

export function contributorLogin(login: string) {
	return <AccountRef provider={projectHost.provider} name={`@${login}`} />;
}
