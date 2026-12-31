import { useId, type ComponentProps, type ReactElement, type ReactNode } from "react";
import { InlineLink } from "@/components/ui/inline-link";

export interface RowIdentityProps {
	/** Opens the person or the place. Without it the name is text. */
	link?: ReactElement;
	/** One line under the name. It says what the list knows: the accounts, the kind, the parent. */
	detail?: ReactNode;
	/** The link, for a list that returns focus to the row. */
	ref?: ComponentProps<typeof InlineLink>["ref"];
}

/** A picture, a name on one line, and one quiet line under it. The name and the line cut at the cell's edge. */
export function RowIdentity({
	picture,
	name,
	link,
	detail,
	ref,
}: RowIdentityProps & { picture: ReactNode; name: ReactNode }) {
	const detailId = useId();
	const described = detail != null && detail !== false;
	return (
		<div className="flex min-w-0 items-center gap-2.5 text-start whitespace-nowrap">
			{picture}
			<div className="grid min-w-0 grow font-medium">
				{/* Two people can share a name: the line under it tells a screen reader which one the link opens. */}
				<InlineLink
					render={link}
					ref={ref}
					lines={1}
					className="max-w-full justify-self-start"
					aria-describedby={described && link ? detailId : undefined}
				>
					{name}
				</InlineLink>
				{described && (
					<div id={detailId} className="truncate text-xs font-normal text-muted-foreground">
						{detail}
					</div>
				)}
			</div>
		</div>
	);
}
