import { hasText } from "@/lib/text";

export function channelName(kind: string | undefined, name: string | undefined) {
	return hasText(name) && (kind === "chat.channel" || kind === "channel") && !name.startsWith("#")
		? `#${name}`
		: name;
}
