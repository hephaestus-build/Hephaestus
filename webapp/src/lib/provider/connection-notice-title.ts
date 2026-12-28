import type { ConnectionProblemTypeSchema } from "@/api/schemas.gen";
import type { WorkspaceNotice } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { getProviderLabel } from "@/lib/provider/provider-labels";

type Cause = (typeof ConnectionProblemTypeSchema)["examples"][number];

const titles = {
	CREDENTIAL_UNREADABLE: (name) => `Hephaestus cannot read the stored credential for ${name}`,
	PROVIDER_SUSPENDED: (name) => `The app is suspended in ${name}`,
	PROVIDER_REFUSED: (name) => `${name} refused access to the app`,
	CREDENTIAL_REFUSED: (name) => `${name} refused access`,
	CREDENTIAL_SHARED: (name) => `Another workspace uses the same ${name} token`,
	CREDENTIAL_EXPIRING: (name) => `The ${name} token expires soon`,
	WEBHOOK_UNAVAILABLE: (name) => `Hephaestus could not confirm a webhook in ${name}`,
	WEBHOOK_AT_OTHER_ADDRESS: (name) => `A webhook in ${name} points to another address`,
	WEBHOOK_CONNECTION_ERROR: (name) => `${name} could not reach Hephaestus for a webhook`,
	WEBHOOK_HTTP_ERROR: (name) => `Hephaestus returned an error for a webhook from ${name}`,
} satisfies Record<Cause, (name: string) => string>;

export function connectionNoticeTitle(notice: WorkspaceNotice) {
	return definitionFor(
		titles,
		notice.cause,
		() => "Connection needs attention",
	)(getProviderLabel(notice.tool));
}
