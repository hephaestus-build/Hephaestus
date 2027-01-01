import type { ReactNode } from "react";
import { InlineLink } from "@/components/ui/inline-link";

interface Props {
	href: string;
	children: ReactNode;
	pending: boolean;
	unavailable: boolean;
	onOpen: () => void;
}

export function DesignLink({ href, children, pending, unavailable, onOpen }: Props) {
	if (unavailable) {
		return (
			<>
				{children} <span role="status">This design isn’t available in Work.</span>{" "}
				<InlineLink href={href} external>
					Open in Figma
				</InlineLink>
			</>
		);
	}
	return (
		<>
			<InlineLink
				href={href}
				aria-busy={pending}
				onClick={(event) => {
					if (
						event.button !== 0 ||
						event.metaKey ||
						event.ctrlKey ||
						event.shiftKey ||
						event.altKey
					) {
						return;
					}
					event.preventDefault();
					if (!pending) {
						onOpen();
					}
				}}
			>
				{children}
			</InlineLink>
			{pending && <span role="status"> Opening design…</span>}
		</>
	);
}
