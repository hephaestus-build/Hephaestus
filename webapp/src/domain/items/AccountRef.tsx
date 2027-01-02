import { cn } from "cn";
import { displayHost, toolByProvider } from "@/domain/integrations/tools";
import { hasText } from "@/lib/text";
import { channelName } from "./channel-name";

interface AccountRefProps {
	provider?: string;
	name: string;
	login?: string;
	/** Supply the host only to distinguish connections of the same tool. */
	host?: string;
	kind?: "person" | "group" | "organization" | "installation" | "channel" | "repository";
	className?: string;
}

/** A label for a known account or place without a link target. Use ItemReference for a full reference. */
export function AccountRef({
	provider,
	name,
	login,
	host,
	kind = "person",
	className,
}: AccountRefProps) {
	const tool = provider === undefined ? undefined : toolByProvider.get(provider);
	const Mark = tool?.mark;
	const server = displayHost(provider, host);
	const label = channelName(kind, name);
	const handle =
		hasText(login) && login.replace(/^@/u, "") !== name.replace(/^@/u, "") ? login : undefined;
	return (
		<span
			className={cn(
				"inline-flex max-w-full min-w-0 flex-wrap items-center gap-x-1.5 gap-y-0.5 align-middle",
				className,
			)}
		>
			{Mark && (
				<>
					<Mark aria-hidden size={16} className="shrink-0 text-foreground forced-colors:hidden" />
					<span className="sr-only forced-colors:not-sr-only">{tool.name} </span>
				</>
			)}
			<bdi className="min-w-0 wrap-anywhere">{label}</bdi>
			{hasText(handle) && (
				<bdi dir="ltr" className="min-w-0 font-normal wrap-anywhere text-muted-foreground">
					{kind === "person" && !handle.startsWith("@") ? "@" : ""}
					{handle}
				</bdi>
			)}
			{hasText(server) && (
				<bdi dir="ltr" className="text-xs font-normal wrap-anywhere text-muted-foreground">
					{server}
				</bdi>
			)}
		</span>
	);
}
