import type { ActivityRepository } from "@/api/types.gen";
import { AccountRef } from "@/integrations/items/AccountRef";
import { ItemReference } from "@/integrations/items/ItemReference";
import { projectHost } from "@/runtime/tool-navigation";

export function contributorLogin(login: string) {
	return <AccountRef provider={projectHost.provider} name={`@${login}`} />;
}

export function repositoryMark(reference: ActivityRepository["reference"]) {
	return <ItemReference to={reference} level="mark" interactive={false} />;
}
