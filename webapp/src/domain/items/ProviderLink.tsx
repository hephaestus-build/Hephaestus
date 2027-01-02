import { cn } from "cn";
import type { ReactNode } from "react";
import { InlineLink } from "@/components/ui/inline-link";
import { address } from "@/lib/external-address";

/** Only link the named part. The caller must have its exact address for the displayed revision. */
export function ProviderLink({
	href,
	children,
	className,
	explicit = false,
}: {
	href?: string | null;
	children: ReactNode;
	className?: string;
	/** The outbound action in an item header or preview always shows its arrow. */
	explicit?: boolean;
}): ReactNode {
	const target = address(href ?? undefined);
	if (!target) {
		return explicit ? null : children;
	}
	return (
		<InlineLink
			href={target.href}
			external
			revealArrowOnIntent={!explicit}
			tone="inherit"
			className={cn(
				"inline-flex min-h-6 max-w-full min-w-6 items-center align-middle pointer-coarse:min-h-11 pointer-coarse:min-w-11 [&>span[aria-hidden]]:inline-flex [&>span[aria-hidden]]:items-center",
				className,
			)}
		>
			{children}
		</InlineLink>
	);
}
