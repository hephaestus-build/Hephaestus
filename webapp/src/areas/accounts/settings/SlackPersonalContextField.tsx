import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";
import { formatDate } from "@/lib/dates";

export interface SlackPersonalContextFieldProps {
	/** Makes the field's ids unique on a page with one field per workspace. */
	workspaceSlug: string;
	slackWorkspaceName: string;
	/** When the person turned it on. */
	grantedAt?: Date;
	/** The withdrawal is on its way to the server. */
	pending: boolean;
	/** Why the last withdrawal did not apply. */
	error?: unknown;
	onRevoke: () => void;
}

/**
 * A grant that the person gave earlier to use their personal context in a Slack DM (ADR 0161). No
 * answer uses it yet, so Hephaestus asks nobody for a new one, and the field shows only while there is
 * a grant to withdraw. Turning it off is one action and always works.
 */
export function SlackPersonalContextField({
	workspaceSlug,
	slackWorkspaceName,
	grantedAt,
	pending,
	error,
	onRevoke,
}: SlackPersonalContextFieldProps) {
	const id = `slack-personal-context-${workspaceSlug}`;
	return (
		<div className="space-y-3">
			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel htmlFor={id}>
						Use my personal context in Slack DMs with {slackWorkspaceName}
					</FieldLabel>
					<FieldDescription id={`${id}-state`}>
						{grantedAt === undefined ? "On." : `On since ${formatDate(grantedAt)}.`}
					</FieldDescription>
					<FieldDescription id={`${id}-use`}>
						Hephaestus does not use this yet. You can turn it off now, but you cannot turn it on
						again until Hephaestus uses it.
					</FieldDescription>
				</FieldContent>
				<Switch
					id={id}
					checked
					pending={pending}
					aria-busy={pending}
					aria-describedby={`${id}-state ${id}-use ${id}-terms`}
					data-agent-hidden
					data-agent-confirm={`Withdraws your consent to use your personal context in your Slack DMs with ${slackWorkspaceName}.`}
					onCheckedChange={(_checked, details) => {
						// The switch shows the saved grant, so it stays on until the server has the change.
						details.cancel();
						onRevoke();
					}}
				/>
			</Field>
			<div id={`${id}-terms`} className="space-y-2 text-sm text-muted-foreground">
				<p>
					You allowed Hephaestus to use your personal context in its answers to your Slack DMs. That
					is your confirmed goals and agreements, your earlier decisions, the status and results of
					your recent requests, and how you like answers. It never uses your conversations in the
					app or the text of your private work.
				</p>
				<p>
					Slack keeps your DMs under its own retention rules, and the owners of the Slack workspace
					or organization can export them. Turning this off stops future use. It does not remove
					copies that Slack already has.
				</p>
				<p>
					This also turns off when you leave this workspace, unlink Slack, or when the Hephaestus
					app is disconnected from Slack.
				</p>
			</div>
			{error !== undefined && <QueryErrorAlert title="Your change was not saved" error={error} />}
		</div>
	);
}
