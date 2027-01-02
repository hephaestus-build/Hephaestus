import { useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { listNotesQueryKey } from "@/api/@tanstack/react-query.gen";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { OPENS_CONVERSATION } from "@/modules/platform/navigation/shared/open-confirmation";

import { ActivityLogContainer } from "./ActivityLogContainer";
import { ConnectedToolsContainer } from "./ConnectedToolsContainer";
import { ConversationListContainer } from "./ConversationListContainer";
import { HephaestusActivityPage } from "./HephaestusActivityPage";
import { PersonalNotesContainer } from "./PersonalNotesContainer";

export function HephaestusActivityContainer({ workspaceSlug }: { workspaceSlug: string }) {
	const queryClient = useQueryClient();
	return (
		<HephaestusActivityPage
			onNotesOpen={() => {
				void queryClient.invalidateQueries({
					queryKey: listNotesQueryKey({ path: { workspaceSlug } }),
				});
			}}
			back={
				<PageBackLink
					render={
						<Link
							to="/w/$workspaceSlug/conversation"
							params={{ workspaceSlug }}
							data-agent-confirm={OPENS_CONVERSATION}
						/>
					}
				>
					Back to Conversation
				</PageBackLink>
			}
			activity={<ActivityLogContainer workspaceSlug={workspaceSlug} />}
			conversations={<ConversationListContainer workspaceSlug={workspaceSlug} />}
			notes={<PersonalNotesContainer workspaceSlug={workspaceSlug} />}
			tools={<ConnectedToolsContainer workspaceSlug={workspaceSlug} />}
		/>
	);
}
