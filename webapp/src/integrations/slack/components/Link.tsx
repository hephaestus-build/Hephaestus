import { cn } from "cn";
import { OutboundMark } from "@/components/ui/inline-link";
import { address } from "@/lib/external-address";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function Link({ text, href }: { text: string; href?: string }) {
	const safe = address(href);
	if (!safe) {
		return <bdi className={cn(s.root, b.link)}>{text}</bdi>;
	}
	return (
		<a className={cn(s.root, b.link)} href={safe.href} target="_blank" rel="noopener noreferrer">
			{text}
			<OutboundMark wordsOnly />
		</a>
	);
}
