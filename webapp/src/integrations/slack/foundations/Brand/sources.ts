const help = "https://slack.com/help/articles/";
const blocks = "https://docs.slack.dev/reference/block-kit/blocks/";
export const sources = {
	richText: `${blocks}rich-text-block/`,
	reply: "https://docs.slack.dev/reference/methods/conversations.replies/",
	brand: "https://slack.com/media-kit",
	display: `${help}213893898-Change-how-messages-are-displayed`,
	schedule: `${help}201457107-Send-schedule-and-draft-messages`,
	event: "https://docs.slack.dev/reference/events/message/",
	thread: `${help}115000769927-Use-threads-to-organize-discussions`,
	count: "https://docs.slack.dev/reference/methods/reactions.get/",
	custom: `${help}206870177-Add-custom-emoji-and-aliases-to-your-workspace`,
	mention: `${help}205240127-Use-mentions-in-Slack`,
	types: `${help}360018112273-Types-of-roles-in-Slack`,
	status: `${help}201864558-Set-your-Slack-status-and-availability`,
	file: `${help}201330736-Add-files-to-Slack`,
	format: `${help}202288908-Format-your-messages-in-Slack`,
	channel: `${help}360017938993-What-is-a-channel`,
	connect: `${help}115004151203-Slack-Connect-guide--work-with-external-organizations`,
	unread: `${help}226410907-View-all-your-unread-messages`,
} satisfies Record<string, string>;
