import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { formatDate } from "@/lib/dates";

import { LongText } from "./LongText";
import { SettingSwitch } from "./SettingsGroup";

export interface SlackPersonalContextFieldProps {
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
	slackWorkspaceName,
	grantedAt,
	pending,
	error,
	onRevoke,
}: SlackPersonalContextFieldProps) {
	return (
		<div className="space-y-3">
			<SettingSwitch
				label={`Use my personal context in Slack DMs with ${slackWorkspaceName}`}
				description={
					<>
						{grantedAt === undefined ? "On." : `On since ${formatDate(grantedAt)}.`} Hephaestus does
						not use this yet. If you turn it off, you cannot turn it on again until it does.{" "}
						<LongText label="Read what you allowed" title="Your personal context in Slack DMs">
							<p>
								You allowed Hephaestus to use your personal context in its answers to your Slack
								DMs. That is your confirmed goals and agreements, your earlier decisions, the status
								and results of your recent requests, and how you like answers. It never uses your
								conversations in the app or the text of your private work.
							</p>
							<p>
								Slack keeps your DMs under its own retention rules, and the owners of the Slack
								workspace or organization can export them. Turning this off stops future use. It
								does not remove copies that Slack already has.
							</p>
							<p>
								This also turns off when you leave this workspace, unlink Slack, or when the
								Hephaestus app is disconnected from Slack.
							</p>
						</LongText>
					</>
				}
				checked
				onChange={onRevoke}
				pending={pending}
				data-agent-hidden
				data-agent-confirm={`Withdraws your consent to use your personal context in your Slack DMs with ${slackWorkspaceName}.`}
			/>
			{error !== undefined && <QueryErrorAlert title="Your change was not saved" error={error} />}
		</div>
	);
}
