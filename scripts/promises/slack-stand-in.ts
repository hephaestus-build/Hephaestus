/** The part of the stand-in that answers as Slack. */
import { parseJson } from "../lib/json.ts";

/** The app's own user in every Slack workspace. */
const BOT = "U0HEPHAESTUS";

const ok = (answered: Record<string, unknown>) => ({
	status: 200,
	body: { ok: true, ...answered },
});

/**
 * Slack, with as many Slack workspaces as a test names: the code of an install is the ID of its Slack workspace, and
 * the token that Slack gives for it ends with that ID.
 */
export class SlackStandIn {
	readonly #messages: { channel: string; message: Record<string, unknown> }[] = [];

	/** What Slack answers, or undefined for a method that no promise needs. */
	answer(
		url: URL,
		body: string,
		authorization: string,
	): { status: number; body: unknown } | undefined {
		const fields = new URLSearchParams(body);
		const team = authorization.replace("Bearer xoxb-", "");
		switch (url.pathname) {
			case "/api/oauth.v2.access": {
				const id = fields.get("code") ?? "";
				const token = { access_token: `xoxb-${id}`, token_type: "bot", bot_user_id: BOT };
				return ok({ ...token, app_id: `A${id.slice(1)}`, team: { id, name: id } });
			}
			case "/api/auth.test": {
				return ok({
					url: `https://${team.toLowerCase()}.slack.com/`,
					team_id: team,
					team,
					user_id: BOT,
					bot_id: "B0HEPHAESTUS",
				});
			}
			case "/api/users.info": {
				const never = { is_restricted: false, is_ultra_restricted: false, is_bot: false };
				const user = { id: fields.get("user"), team_id: team, ...never, is_app_user: false };
				return ok({ user });
			}
			case "/api/chat.postMessage": {
				const channel = fields.get("channel") ?? "";
				const ts = `${1_760_000_000 + this.#messages.length}.000100`;
				const metadata = parseJson(fields.get("metadata") ?? "{}");
				this.#messages.push({
					channel,
					message: { type: "message", user: BOT, ts, text: fields.get("text"), metadata },
				});
				return ok({ channel, ts });
			}
			case "/api/conversations.history":
			case "/api/conversations.replies": {
				const own = this.#messages.filter(({ channel }) => channel === fields.get("channel"));
				return ok({ messages: own.map(({ message }) => message), has_more: false });
			}
			default: {
				return undefined;
			}
		}
	}
}
