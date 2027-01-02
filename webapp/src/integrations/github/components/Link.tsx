import { cn } from "cn";
import { OutboundMark } from "@/components/ui/inline-link";
import { address } from "@/lib/external-address";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** An excerpt without an authorized destination stays plain text. */
export function Link({
	text,
	href,
	muted = false,
}: {
	text: string;
	href?: string;
	muted?: boolean;
}) {
	const url = address(href);
	if (!url) {
		return <bdi className={s.base}>{text}</bdi>;
	}
	return (
		<a
			className={cn(s.base, s.line, p.link)}
			data-muted={muted || undefined}
			href={url.href}
			target="_blank"
			rel="noopener noreferrer"
		>
			<bdi>{text}</bdi>
			<OutboundMark />
		</a>
	);
}
