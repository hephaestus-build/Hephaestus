import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { PanelState } from "@/lib/panel-state";

type Audience = "shared" | "private";
/** The level above the connection that turned the conversations off. */
type HigherLevel = "organization" | "workspace";

interface ConversationSwitch {
	/** The value of this connection. It stays as it is while a higher level is off. */
	enabled: boolean;
	offAbove?: HigherLevel;
}

interface ConnectionConversationsProps {
	integration: "GitHub" | "GitLab" | "Slack" | "Outline" | "Figma";
	/** Only an integration with direct messages has `private`. */
	conversations: PanelState<{ shared: ConversationSwitch; private?: ConversationSwitch }>;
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

const OFF_ABOVE = {
	organization: {
		badge: "Off for the organization",
		reason: () => "An organization admin turned Mentoring off",
	},
	workspace: {
		badge: "Off for the workspace",
		reason: (label: string) => `${label} are off in the Mentoring settings of this workspace`,
	},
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
		<Section level={3} title="Conversations">
			{conversations.status === "loading" && (
				<LoadingRegion label="Loading the conversation settings…">
					<Skeleton className="h-16 w-full" />
				</LoadingRegion>
			)}
			{conversations.status === "error" && (
				<QueryErrorAlert title="We could not load the conversation settings" {...conversations} />
			)}
			{conversations.status === "ready" && (
				<div className="space-y-4">
					<ConversationField
						label="Shared conversations"
						{...conversations.shared}
						pending={saving !== undefined}
						onChange={(enabled) => onChange("shared", enabled)}
						on={SHARED[integration]}
						off="When this is off, Hephaestus writes nothing there. Reviews still run, and their Findings are in Hephaestus."
						silent="Hephaestus writes nothing here"
					/>
					{conversations.private !== undefined && (
						<ConversationField
							label="Private conversations"
							{...conversations.private}
							pending={saving !== undefined}
							onChange={(enabled) => onChange("private", enabled)}
							on={`People write with Hephaestus in direct messages in ${integration}, which only they can read. Each person must allow direct messages first.`}
							off="When this is off, nobody can write with Hephaestus there. Earlier messages stay readable."
							silent="nobody can write with Hephaestus in a direct message"
						/>
					)}
				</div>
			)}
		</Section>
	);
}

function ConversationField({
	label,
	enabled,
	offAbove,
	pending,
	onChange,
	on,
	off,
	silent,
}: ConversationSwitch & {
	label: string;
	pending: boolean;
	onChange: (enabled: boolean) => void;
	/** What Hephaestus does while the switch is on. */
	on: string;
	/** What changes when the admin turns the switch off. */
	off: string;
	/** What a higher level that is off means here, as the end of a sentence. */
	silent: string;
}) {
	return (
		<Field orientation="horizontal">
			<FieldContent>
				<div className="flex flex-wrap items-center gap-2">
					<FieldLabel>{label}</FieldLabel>
					{offAbove !== undefined && <Badge variant="outline">{OFF_ABOVE[offAbove].badge}</Badge>}
				</div>
				{offAbove !== undefined && (
					<FieldDescription>
						{OFF_ABOVE[offAbove].reason(label)}, so {silent}. This switch keeps its value.
					</FieldDescription>
				)}
				<FieldDescription>{offAbove === undefined ? `${on} ${off}` : on}</FieldDescription>
			</FieldContent>
			<Switch
				data-agent-confirm={`Turns ${enabled ? "off" : "on"} ${label.toLowerCase()} for this connection.`}
				checked={enabled}
				pending={pending}
				onCheckedChange={(next, details) => {
					details.cancel();
					onChange(next);
				}}
			/>
		</Field>
	);
}
