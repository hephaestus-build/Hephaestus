import { SettingGroup, SettingSkeleton } from "@/components/patterns/forms/SettingGroup";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	type ConversationLevelAbove,
	ConversationSwitch,
} from "@/domain/feedback/ConversationSwitch";
import type { PanelState } from "@/lib/panel-state";

type Audience = "shared" | "private";

interface ConnectionConversation {
	/** The value of this connection. It stays as it is while a higher level is off. */
	enabled: boolean;
	offAbove?: ConversationLevelAbove;
}

interface ConnectionConversationsProps {
	integration: "GitHub" | "GitLab" | "Slack" | "Outline" | "Figma";
	/** An audience that the integration does not have is absent: only Slack has `private`. */
	conversations: PanelState<{ shared?: ConnectionConversation; private?: ConnectionConversation }>;
	/** The switch whose change is on its way. Both switches wait for it. */
	saving?: Audience;
	onChange: (audience: Audience, enabled: boolean) => void;
}

const SHARED = {
	GitHub:
		"Hephaestus comments and answers in the repositories of this connection. Everybody who can read the work can read that.",
	GitLab:
		"Hephaestus comments and answers in the projects of this connection. Everybody who can read the work can read that.",
	Slack:
		"Hephaestus answers in the channels of this connection. Everybody in the channel can read that.",
	Outline:
		"Hephaestus comments and answers in the collections of this connection. Everybody who can read the document can read that.",
	Figma:
		"Hephaestus comments and answers in the files of this connection. Everybody who can open the file can read that.",
};

/**
 * Where Hephaestus takes part through one connection. A shared conversation is one that everybody
 * who can read the work or the channel can read. A private conversation is a direct message.
 */
export function ConnectionConversations({
	integration,
	conversations,
	saving,
	onChange,
}: ConnectionConversationsProps) {
	return (
		<SettingGroup
			level={3}
			title="Conversations"
			aria-busy={conversations.status === "loading" || undefined}
			notice={
				conversations.status === "error" && (
					<QueryErrorAlert title="We could not load the conversation settings" {...conversations} />
				)
			}
		>
			{conversations.status === "loading" && <SettingSkeleton />}
			{conversations.status === "ready" && conversations.shared !== undefined && (
				<ConversationSwitch
					label="Shared conversations"
					{...conversations.shared}
					pending={saving !== undefined}
					onChange={(enabled) => onChange("shared", enabled)}
					on={SHARED[integration]}
					off="When this is off, Hephaestus writes nothing there. Reviews still run, and their Checks and Findings are in Hephaestus."
					silent="Hephaestus writes nothing here"
				/>
			)}
			{conversations.status === "ready" && conversations.private !== undefined && (
				<ConversationSwitch
					label="Private conversations"
					{...conversations.private}
					pending={saving !== undefined}
					onChange={(enabled) => onChange("private", enabled)}
					on={`People write with Hephaestus in direct messages in ${integration}, which only they can read. Each person must allow direct messages first.`}
					off="When this is off, nobody can write with Hephaestus there. Earlier messages stay readable."
					silent="nobody can write with Hephaestus in a direct message"
				/>
			)}
		</SettingGroup>
	);
}
